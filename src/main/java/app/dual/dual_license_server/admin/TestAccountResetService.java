package app.dual.dual_license_server.admin;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import lombok.RequiredArgsConstructor;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.admin.dto.response.AdminTestAccountsResetResponse;
import app.dual.dual_license_server.auth.AppleTokenService;
import app.dual.dual_license_server.auth.ConsoleTotpPending;
import app.dual.dual_license_server.auth.EmailCodeService;
import app.dual.dual_license_server.auth.PendingSignIn;
import app.dual.dual_license_server.auth.SignUpToken;
import app.dual.dual_license_server.billing.BillingReset;
import app.dual.dual_license_server.billing.Subscription.OwnerType;
import app.dual.dual_license_server.business.AuditEvent;
import app.dual.dual_license_server.business.Business;
import app.dual.dual_license_server.business.BusinessInvite;
import app.dual.dual_license_server.business.BusinessMember;
import app.dual.dual_license_server.business.BusinessRole;
import app.dual.dual_license_server.business.BusinessService;
import app.dual.dual_license_server.business.Workspace;
import app.dual.dual_license_server.business.WorkspaceMember;
import app.dual.dual_license_server.common.TestAccounts;
import app.dual.dual_license_server.common.security.DataCipher;
import app.dual.dual_license_server.common.security.RefreshToken;
import app.dual.dual_license_server.device.Device;
import app.dual.dual_license_server.license.License;
import app.dual.dual_license_server.linkedaccount.LinkedAccount;
import app.dual.dual_license_server.linkedaccount.LinkedAccountDevice;
import app.dual.dual_license_server.linkedaccount.LinkedAccountService;
import app.dual.dual_license_server.report.SiteFailure;
import app.dual.dual_license_server.user.AccountDeletionToken;
import app.dual.dual_license_server.user.Identity;
import app.dual.dual_license_server.user.ProductEvent;
import app.dual.dual_license_server.user.User;
import app.dual.dual_license_server.user.UserActivityDay;

/**
 * Deletes test accounts ({@link TestAccounts}) and everything that belongs to them, for good: no
 * tombstones and no emails. Test users, invites and staff are found by their email first; every
 * delete after that is restricted to those ids. Not one transaction: Businesses and users go last
 * among their own data, so after a failure part-way running it again finds and finishes the rest.
 */
@Service
@RequiredArgsConstructor
public class TestAccountResetService {

	private final StaffAccess access;

	private final StaffAuditService audit;

	private final TestAccounts testAccounts;

	private final BillingReset billing;

	private final BusinessService business;

	private final LinkedAccountService linkedAccounts;

	private final EmailCodeService codes;

	private final AppleTokenService appleTokens;

	private final DataCipher cipher;

	private final ReactiveMongoTemplate mongo;

	/** An invite to a test address, with the address. */
	private record Invited(BusinessInvite invite, String email) {
	}

	/** Everything to delete, by id; {@code emails} has every test address found. */
	private record Targets(List<String> userIds, List<String> staffIds, List<String> inviteIds, List<String> businessIds,
			Set<String> emails) {
	}

	/**
	 * {@code POST /admin/v1/test-accounts/reset} (OWNER, step-up). The calling staff member stays even
	 * with a test address. Audited {@code test-accounts.reset} with the counts.
	 */
	public Mono<AdminTestAccountsResetResponse> reset(StaffPrincipal principal, String reason, String totpCode) {
		return this.access.caller(principal, StaffRole.OWNER)
			.flatMap(caller -> this.access.stepUp(caller, totpCode))
			.flatMap(actor -> targets(actor)
				.flatMap(targets -> {
					Map<String, Long> counts = new LinkedHashMap<>();
					return deleteBusinesses(targets, counts)
						.then(Mono.defer(() -> deleteInvites(targets, counts)))
						.then(Mono.defer(() -> deleteUsers(targets, counts)))
						.then(Mono.defer(() -> deleteStaff(targets, counts)))
						.then(Mono.defer(() -> this.codes.forget(targets.emails())))
						.then(Mono.defer(() -> this.audit.record(actor, StaffAuditService.Entry.builder()
							.action("test-accounts.reset")
							.targetType("test-accounts")
							.reason(reason)
							.details(Map.copyOf(counts))
							.build())))
						.then(Mono.fromSupplier(() -> response(counts)));
				}));
	}

	private Mono<Targets> targets(Staff caller) {
		Mono<List<User>> users = withTestEmail(User.class, User::email);
		Mono<List<Staff>> staff = withTestEmail(Staff.class, Staff::email);
		Mono<List<SignUpToken>> signUps = withTestEmail(SignUpToken.class, SignUpToken::email);
		// Invites keep only a hash and the encrypted address, so each one is decrypted to check it.
		Mono<List<Invited>> invites = this.mongo.findAll(BusinessInvite.class)
			.concatMap(invite -> Mono.fromCallable(() -> new Invited(invite, this.cipher.decrypt(invite.emailEnc())))
				// Unreadable (an older data key): not known to be a test address, so it stays.
				.onErrorComplete())
			.filter(invited -> this.testAccounts.isTest(invited.email()))
			.collectList();
		return Mono.zip(users, staff, signUps, invites).flatMap(found -> {
			List<String> userIds = found.getT1().stream().map(User::id).toList();
			List<BusinessInvite> toTest = found.getT4().stream().map(Invited::invite).toList();
			Set<String> emails = Stream
				.of(found.getT1().stream().map(User::email), found.getT2().stream().map(Staff::email),
						found.getT3().stream().map(SignUpToken::email), found.getT4().stream().map(Invited::email))
				.flatMap(Function.identity())
				.collect(Collectors.toSet());
			// Also a Business whose Owner was invited at a test address and never joined.
			List<String> awaitingOwner = toTest.stream()
				.filter(invite -> invite.businessRole() == BusinessRole.OWNER)
				.map(BusinessInvite::businessId)
				.toList();
			Query owned = Query.query(new Criteria().orOperator(Criteria.where("ownerUserId").in(userIds),
					Criteria.where("_id").in(awaitingOwner).and("ownerUserId").isNull()));
			return this.mongo.find(owned, Business.class).map(Business::id).collectList()
				.map(businessIds -> new Targets(userIds,
						found.getT2().stream().map(Staff::id).filter(id -> !id.equals(caller.id())).toList(),
						toTest.stream().map(BusinessInvite::id).toList(), businessIds, emails));
		});
	}

	private <T> Mono<List<T>> withTestEmail(Class<T> type, Function<T, String> email) {
		return this.mongo.find(Query.query(Criteria.where("email").regex(this.testAccounts.emailPattern())), type)
			.filter(found -> this.testAccounts.isTest(email.apply(found)))
			.collectList();
	}

	private Mono<Void> deleteBusinesses(Targets targets, Map<String, Long> counts) {
		List<String> ids = targets.businessIds();
		// Members with a normal address keep their account, as when any Business is deleted.
		Query others = Query.query(Criteria.where("businessId").in(ids).and("userId").nin(targets.userIds()));
		return this.billing.delete(OwnerType.BUSINESS, ids, counts)
			.thenMany(Flux.defer(() -> this.mongo.find(others, BusinessMember.class)))
			.concatMap(member -> this.business.removeMember(member).then(Mono.fromRunnable(() -> counts.merge("members", 1L, Long::sum))))
			.then(remove("members", "businessId", ids, BusinessMember.class, counts))
			.then(remove("linkedAccounts", "businessId", ids, LinkedAccount.class, counts))
			.then(remove(null, "businessId", ids, LinkedAccountDevice.class, counts))
			.then(remove(null, "businessId", ids, WorkspaceMember.class, counts))
			.then(remove(null, "businessId", ids, Workspace.class, counts))
			.then(remove(null, "businessId", ids, AuditEvent.class, counts))
			.then(removeNotes(Note.TargetType.BUSINESS, ids))
			// Late: an Owner invite is how a Business whose Owner never joined is found again.
			.then(remove("invites", "businessId", ids, BusinessInvite.class, counts))
			.then(remove("businesses", "_id", ids, Business.class, counts));
	}

	private Mono<Void> deleteInvites(Targets targets, Map<String, Long> counts) {
		return remove("invites", "_id", targets.inviteIds(), BusinessInvite.class, counts)
			.then(this.mongo.remove(Query.query(Criteria.where("email").in(targets.emails())), SignUpToken.class))
			.then();
	}

	private Mono<Void> deleteUsers(Targets targets, Map<String, Long> counts) {
		List<String> ids = targets.userIds();
		return this.billing.delete(OwnerType.USER, ids, counts)
			.then(remove("members", "userId", ids, BusinessMember.class, counts))
			.then(remove(null, "userId", ids, WorkspaceMember.class, counts))
			.then(remove("linkedAccounts", "userId", ids, LinkedAccount.class, counts))
			// In Businesses that stay, the other members' devices must learn about the delete.
			.then(this.linkedAccounts.deleteAddedBy(ids))
			.doOnNext(deleted -> counts.merge("linkedAccounts", deleted, Long::sum))
			.then(remove(null, "userId", ids, LinkedAccountDevice.class, counts))
			.then(remove("licenses", "userId", ids, License.class, counts))
			.then(remove("refreshTokens", "userId", ids, RefreshToken.class, counts))
			.then(remove("devices", "userId", ids, Device.class, counts))
			.then(this.appleTokens.queueRevocations(ids))
			.then(remove(null, "userId", ids, Identity.class, counts))
			.then(remove(null, "userId", ids, PendingSignIn.class, counts))
			.then(remove(null, "userId", ids, ConsoleTotpPending.class, counts))
			.then(remove(null, "userId", ids, AccountDeletionToken.class, counts))
			.then(remove(null, "userId", ids, ProductEvent.class, counts))
			.then(remove(null, "userId", ids, UserActivityDay.class, counts))
			.then(remove(null, "userId", ids, SiteFailure.class, counts))
			.then(removeNotes(Note.TargetType.USER, ids))
			.then(remove("users", "_id", ids, User.class, counts))
			.then(this.appleTokens.revokeQueued(ids));
	}

	private Mono<Void> deleteStaff(Targets targets, Map<String, Long> counts) {
		List<String> ids = targets.staffIds();
		return remove(null, "staffId", ids, StaffSession.class, counts)
			.then(remove(null, "staffId", ids, StaffPendingSignIn.class, counts))
			.then(remove("staff", "_id", ids, Staff.class, counts));
	}

	private Mono<Void> removeNotes(Note.TargetType type, Collection<String> ids) {
		return this.mongo.remove(Query.query(Criteria.where("targetType").is(type).and("targetId").in(ids)), Note.class).then();
	}

	/** Deletes the documents whose {@code field} is one of {@code ids} (none when empty), counted under {@code name} if given. */
	private Mono<Void> remove(String name, String field, Collection<String> ids, Class<?> type, Map<String, Long> counts) {
		return this.mongo.remove(Query.query(Criteria.where(field).in(ids)), type)
			.doOnNext(result -> {
				if (name != null) {
					counts.merge(name, result.getDeletedCount(), Long::sum);
				}
			})
			.then();
	}

	private static AdminTestAccountsResetResponse response(Map<String, Long> counts) {
		Function<String, Long> count = name -> counts.getOrDefault(name, 0L);
		return AdminTestAccountsResetResponse.builder()
			.users(count.apply("users"))
			.businesses(count.apply("businesses"))
			.staff(count.apply("staff"))
			.members(count.apply("members"))
			.invites(count.apply("invites"))
			.devices(count.apply("devices"))
			.licenses(count.apply("licenses"))
			.refreshTokens(count.apply("refreshTokens"))
			.linkedAccounts(count.apply("linkedAccounts"))
			.subscriptionsCancelled(count.apply("subscriptionsCancelled"))
			.subscriptionCancelsFailed(count.apply("subscriptionCancelsFailed"))
			.subscriptions(count.apply("subscriptions"))
			.payments(count.apply("payments"))
			.refunds(count.apply("refunds"))
			.billingEvents(count.apply("billingEvents"))
			.build();
	}

}
