package app.dual.dual_license_server.user;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.List;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.reactive.TransactionalEventPublisher;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.billing.PlanCatalog;
import app.dual.dual_license_server.business.MembershipService;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.user.dto.response.MeResponse;
import app.dual.dual_license_server.user.event.UserSignedUpEvent;
import app.dual.dual_license_server.user.mapper.UserMapper;

/** Users and their sign-in identities: lookup, linking a new identity, explicit creation, profile. */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserService {

	static final int MAX_DISPLAY_NAME = 80;

	private final UserRepository users;

	private final IdentityRepository identities;

	private final TransactionalOperator transactional;

	private final TransactionalEventPublisher events;

	private final UserMapper mapper;

	private final PlanCatalog plans;

	private final MembershipService memberships;

	private final Clock clock;

	/** {@code GET /v1/me}: the access-token check already confirmed the user exists and is active. */
	public Mono<MeResponse> me(String userId) {
		return this.users.findById(userId).flatMap(this::toMe);
	}

	/** {@code PATCH /v1/me}: saves the trimmed display name, or 400 if it breaks the name rules. */
	public Mono<MeResponse> updateDisplayName(String userId, String displayName) {
		log.info("Updating display name: userId={}", userId);
		return Mono.fromCallable(() -> requireDisplayName(displayName))
			.flatMap(name -> this.users.findById(userId).flatMap(user -> this.users.save(user.withDisplayName(name))))
			.flatMap(this::toMe);
	}

	public Mono<User> findById(String userId) {
		return this.users.findById(userId);
	}

	public Mono<Boolean> emailExists(String email) {
		return this.users.findByEmail(email).hasElement();
	}

	/**
	 * The existing user for this identity: by the identity itself, else by its verified email, in
	 * which case the identity is linked to that user (e.g. Google added to an email-code user).
	 * Empty if there is no such user; never creates one.
	 */
	public Mono<User> findAndLink(SignInIdentity identity) {
		Mono<User> byIdentity = findByIdentity(identity);
		String email = identity.verifiedEmail();
		Mono<User> byEmail = (email == null) ? Mono.empty()
				: this.users.findByEmail(email).flatMap(user -> this.identities.insert(newIdentity(user, identity)).thenReturn(user));
		return this.transactional.transactional(byIdentity.switchIfEmpty(Mono.defer(() -> byEmail)))
			// Two requests linking the same identity at once: the other one linked it.
			.onErrorResume(DuplicateKeyException.class, _ -> byIdentity);
	}

	/** True if this identity, or a user with its verified email, already exists. */
	public Mono<Boolean> exists(SignInIdentity identity) {
		String email = identity.verifiedEmail();
		return findByIdentity(identity).hasElement()
			.flatMap(found -> found || email == null ? Mono.just(found) : emailExists(email));
	}

	/**
	 * The trimmed display name if it has 1 to 80 characters; otherwise 400 with a
	 * {@code displayName} field error, the same shape as other validation errors.
	 */
	public static String requireDisplayName(String raw) {
		String name = (raw == null) ? "" : raw.trim();
		if (name.isEmpty() || name.length() > MAX_DISPLAY_NAME) {
			String message = name.isEmpty() ? "must not be blank" : "size must be between 1 and " + MAX_DISPLAY_NAME;
			throw new ApiException(ErrorCode.BAD_REQUEST, "Invalid request content.")
				.with("errors", List.of(Map.of("field", "displayName", "message", message)));
		}
		return name;
	}

	/**
	 * Creates a user with this identity (explicit sign-up only). A verified email is required
	 * (422 {@code /problems/email-required}), so no user is created without one. Publishes
	 * {@link UserSignedUpEvent} in the same transaction; listeners see it only after commit. If a
	 * concurrent request created the same identity or email first, that user is returned (linked).
	 */
	public Mono<User> create(SignInIdentity identity, String displayName) {
		return create(identity, displayName, null);
	}

	/**
	 * As above; when the email has a pending Business invite the user joins that Business in the
	 * same transaction (edition BUSINESS, its plan, a member row, the invite used up). See
	 * {@link MembershipService#prepareJoin} for the 410 and 403 cases.
	 */
	public Mono<User> create(SignInIdentity identity, String displayName, String inviteToken) {
		String email = identity.verifiedEmail();
		if (email == null) {
			return Mono.error(new ApiException(ErrorCode.EMAIL_REQUIRED));
		}
		Mono<User> create = this.memberships.prepareJoin(email, inviteToken)
			.map(Optional::of)
			.defaultIfEmpty(Optional.empty())
			.flatMap(join -> {
			Instant now = this.clock.instant();
			User personal = User.builder()
				.id(Ids.newId())
				.email(email)
				.status(User.Status.ACTIVE)
				.planCode(this.plans.freePlanCode(User.Edition.PERSONAL))
				.displayName(displayName)
				.edition(User.Edition.PERSONAL)
				.createdAt(now)
				.build();
			User user = join.map(found -> MembershipService.asMember(personal, found)).orElse(personal);
			return this.users.insert(user)
				.flatMap(saved -> this.identities.insert(newIdentity(saved, identity)).thenReturn(saved))
				.flatMap(saved -> join.map(found -> this.memberships.completeJoin(found, saved)).orElse(Mono.just(saved)))
				.flatMap(saved -> this.events.publishEvent(new UserSignedUpEvent(saved.id(), saved.email())).thenReturn(saved));
		});
		return this.transactional.transactional(create)
			.onErrorResume(DuplicateKeyException.class, _ -> findAndLink(identity))
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.ACCOUNT_EXISTS)));
	}

	public Mono<User> recordSignIn(User user) {
		return this.users.save(user.withLastSignInAt(this.clock.instant()));
	}

	/** Errors with 403 {@code /problems/account-disabled} unless the user is active. */
	public static Mono<User> requireActive(User user) {
		return user.isActive() ? Mono.just(user) : Mono.error(new ApiException(ErrorCode.ACCOUNT_DISABLED));
	}

	private Mono<MeResponse> toMe(User user) {
		return this.memberships.summary(user)
			.map(Optional::of)
			.defaultIfEmpty(Optional.empty())
			.map(business -> this.mapper.toMe(user.withPlanCode(this.plans.canonicalCode(user.planCode())),
					this.plans.limits(user.planCode()), business.orElse(null)));
	}

	private Mono<User> findByIdentity(SignInIdentity identity) {
		return this.identities.findByProviderAndSubject(identity.provider(), identity.subject())
			.flatMap(found -> this.users.findById(found.userId()));
	}

	private Identity newIdentity(User user, SignInIdentity identity) {
		return new Identity(Ids.newId(), user.id(), identity.provider(), identity.subject(), this.clock.instant());
	}

}
