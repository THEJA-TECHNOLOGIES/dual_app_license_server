package app.dual.dual_license_server.linkedaccount;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.auth.SignInBudget;
import app.dual.dual_license_server.common.PlanProperties;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.common.ratelimit.RateLimiter;
import app.dual.dual_license_server.common.security.DataCipher;
import app.dual.dual_license_server.linkedaccount.LinkedAccount.Type;
import app.dual.dual_license_server.linkedaccount.dto.request.LinkedAccountOrderRequest;
import app.dual.dual_license_server.linkedaccount.dto.request.LinkedAccountRequest;
import app.dual.dual_license_server.linkedaccount.dto.response.LinkedAccountListResponse;
import app.dual.dual_license_server.linkedaccount.dto.response.LinkedAccountResponse;
import app.dual.dual_license_server.linkedaccount.mapper.LinkedAccountMapper;
import app.dual.dual_license_server.user.User;
import app.dual.dual_license_server.user.UserService;

/**
 * The user's synced linked-account list. Writes are last-version-wins per item (the app raises
 * {@code version} on each change), deletes win over updates, and the plan's
 * {@code max-linked-accounts} applies only to creating, so a downgrade never removes anything.
 */
@Service
@RequiredArgsConstructor
public class LinkedAccountService {

	/** How long tombstones are kept (the TTL on {@code deletedAt}); an older {@code since} gets the full list. */
	static final Duration SYNC_WINDOW = Duration.ofDays(90);

	private static final int MAX_LABEL = 60;

	private static final String UUID_PATTERN = "^[0-9a-fA-F]{8}-([0-9a-fA-F]{4}-){3}[0-9a-fA-F]{12}$";

	private final LinkedAccountRepository accounts;

	private final ReactiveMongoTemplate mongo;

	private final UserService users;

	private final PlanProperties plans;

	private final DataCipher cipher;

	private final LinkedAccountMapper mapper;

	private final RateLimiter rateLimiter;

	private final Clock clock;

	/** Live list by {@code order} ({@code full}), or everything changed since {@code since} with tombstones. */
	public Mono<LinkedAccountListResponse> list(String userId, Instant since) {
		Instant now = this.clock.instant();
		boolean full = since == null || since.isBefore(now.minus(SYNC_WINDOW));
		return personalOnly(userId).then(list(userId, since, now, full));
	}

	private Mono<LinkedAccountListResponse> list(String userId, Instant since, Instant now, boolean full) {
		Flux<LinkedAccount> items = full ? this.accounts.findByUserIdAndDeletedAtIsNull(userId, Sort.by("order", "createdAt"))
				: this.accounts.findByUserIdAndUpdatedAtGreaterThanEqual(userId, since, Sort.by("updatedAt"));
		return items.map(this::toResponse).collectList().map(list -> new LinkedAccountListResponse(list, now, full));
	}

	/**
	 * Creates (within the plan limit) or updates one item. A stale version or a deleted item
	 * returns the stored copy unchanged; another user's id is 404.
	 */
	public Mono<LinkedAccountResponse> put(String userId, String id, LinkedAccountRequest body) {
		return writeBudget(userId).then(Mono.fromCallable(() -> validLabel(id, body)))
			.flatMap(label -> this.accounts.findById(id)
				.flatMap(existing -> update(userId, existing, body, label))
				.switchIfEmpty(Mono.defer(() -> create(userId, id, body, label))))
			.map(this::toResponse);
	}

	/** Marks the item deleted and raises its version; already deleted is a no-op. */
	public Mono<Void> delete(String userId, String id) {
		return writeBudget(userId).then(this.accounts.findById(id))
			.filter(account -> account.userId().equals(userId))
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.LINKED_ACCOUNT_NOT_FOUND)))
			.flatMap(_ -> {
				Instant now = this.clock.instant();
				return this.mongo.updateFirst(ownLive(userId, id),
						new Update().set("deletedAt", now).set("updatedAt", now).inc("version", 1), LinkedAccount.class);
			})
			.then();
	}

	/**
	 * Sets {@code order} of the user's own live items and raises the version of each one whose
	 * order changed, so devices applying only higher versions pick it up; unknown ids are ignored.
	 */
	public Mono<Void> reorder(String userId, List<LinkedAccountOrderRequest> entries) {
		return writeBudget(userId).thenMany(Flux.fromIterable(entries))
			.concatMap(entry -> this.mongo.updateFirst(
					ownLive(userId, entry.id()).addCriteria(Criteria.where("order").ne(entry.order())),
					new Update().set("order", entry.order()).set("updatedAt", this.clock.instant()).inc("version", 1),
					LinkedAccount.class))
			.then();
	}

	/** Hard-deletes all of the user's items (sync turned off in the app). */
	public Mono<Void> deleteAll(String userId) {
		return writeBudget(userId).then(this.accounts.deleteByUserId(userId)).then();
	}

	private Mono<LinkedAccount> update(String userId, LinkedAccount existing, LinkedAccountRequest body, String label) {
		if (!existing.userId().equals(userId)) {
			return Mono.error(new ApiException(ErrorCode.LINKED_ACCOUNT_NOT_FOUND));
		}
		if (existing.deletedAt() != null) {
			return Mono.just(existing);
		}
		Query newer = ownLive(userId, existing.id()).addCriteria(Criteria.where("version").lt(body.version()));
		Update update = new Update().set("label", label)
			.set("type", body.type())
			.set("identifierEnc", encryptIdentifier(body))
			.set("domain", body.domain())
			.set("color", body.color())
			.set("order", body.order())
			.set("version", body.version())
			.set("updatedAt", this.clock.instant());
		return this.mongo.findAndModify(newer, update, FindAndModifyOptions.options().returnNew(true), LinkedAccount.class)
			// Not newer (or deleted meanwhile): the app adopts the stored copy.
			.switchIfEmpty(Mono.defer(() -> this.accounts.findById(existing.id())));
	}

	private Mono<LinkedAccount> create(String userId, String id, LinkedAccountRequest body, String label) {
		Instant now = this.clock.instant();
		LinkedAccount account = LinkedAccount.builder()
			.id(id)
			.userId(userId)
			.label(label)
			.type(body.type())
			.identifierEnc(encryptIdentifier(body))
			.domain(body.domain())
			.color(body.color())
			.order(body.order())
			.version(body.version())
			.createdAt(now)
			.updatedAt(now)
			.build();
		return checkLimit(userId).then(this.accounts.insert(account))
			// The same id created concurrently (e.g. by another device): treat this one as an update.
			.onErrorResume(DuplicateKeyException.class,
					_ -> this.accounts.findById(id).flatMap(existing -> update(userId, existing, body, label)));
	}

	/** 409 {@code /problems/plan-limit} when the user already has as many live items as the plan allows. */
	private Mono<Void> checkLimit(String userId) {
		return this.users.findById(userId)
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.UNAUTHORIZED)))
			.flatMap(user -> {
				int limit = this.plans.limits(user.planCode()).maxLinkedAccounts();
				if (limit == PlanProperties.UNLIMITED) {
					return Mono.empty();
				}
				return this.accounts.countByUserIdAndDeletedAtIsNull(userId)
					.flatMap(count -> (count >= limit)
							? Mono.error(new ApiException(ErrorCode.PLAN_LIMIT,
									"Your plan allows " + limit + " linked account(s). Upgrade or remove one to add another.")
								.with("limit", limit))
							: Mono.empty());
			});
	}

	/** Business users get 403 {@code /problems/personal-only}, then the write budget applies. */
	private Mono<Void> writeBudget(String userId) {
		SignInBudget budget = SignInBudget.LINKED_ACCOUNT_WRITE;
		return personalOnly(userId).then(this.rateLimiter.check(budget.keyPrefix + userId, budget.perHour, SignInBudget.WINDOW));
	}

	/** Personal linked accounts are for Personal users only (Business ones come with workspaces). */
	private Mono<Void> personalOnly(String userId) {
		return this.users.findById(userId)
			.filter(user -> user.edition() == User.Edition.BUSINESS)
			.flatMap(_ -> Mono.error(new ApiException(ErrorCode.PERSONAL_ONLY)));
	}

	private static Query ownLive(String userId, String id) {
		return Query.query(Criteria.where("_id").is(id).and("userId").is(userId).and("deletedAt").isNull());
	}

	private String encryptIdentifier(LinkedAccountRequest body) {
		return StringUtils.hasText(body.identifier()) ? this.cipher.encrypt(body.identifier().trim()) : null;
	}

	private LinkedAccountResponse toResponse(LinkedAccount account) {
		return this.mapper.toResponse(account, this.cipher);
	}

	/**
	 * Rules bean validation cannot express: the id is a UUID, the label is 1 to 60 characters
	 * after trimming, and {@code domain} is required for CUSTOM and refused for other types. 400
	 * with field errors, the same shape as other validation errors. Returns the trimmed label.
	 */
	private static String validLabel(String id, LinkedAccountRequest body) {
		List<Map<String, String>> errors = new ArrayList<>();
		if (!id.matches(UUID_PATTERN)) {
			errors.add(Map.of("field", "id", "message", "must be a UUID"));
		}
		String label = body.label().trim();
		if (label.isEmpty() || label.length() > MAX_LABEL) {
			errors.add(Map.of("field", "label", "message",
					label.isEmpty() ? "must not be blank" : "size must be between 1 and " + MAX_LABEL));
		}
		if (body.type() == Type.CUSTOM && body.domain() == null) {
			errors.add(Map.of("field", "domain", "message", "is required for CUSTOM"));
		}
		if (body.type() != Type.CUSTOM && body.domain() != null) {
			errors.add(Map.of("field", "domain", "message", "must be null unless type is CUSTOM"));
		}
		if (!errors.isEmpty()) {
			throw new ApiException(ErrorCode.BAD_REQUEST, "Invalid request content.").with("errors", errors);
		}
		return label;
	}

}
