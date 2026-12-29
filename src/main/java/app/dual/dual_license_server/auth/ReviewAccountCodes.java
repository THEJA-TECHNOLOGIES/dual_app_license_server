package app.dual.dual_license_server.auth;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.admin.StaffRepository;
import app.dual.dual_license_server.business.MembershipService;
import app.dual.dual_license_server.common.ReviewAccount;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.common.ratelimit.RateLimiter;

/**
 * The fixed code of the store {@link ReviewAccount}. Used only by {@link EmailCodeService} for app
 * sign-in and for deleting the signed-in account; the console, Theja Admin, step-up, Business
 * deletion and the website's account deletion never ask here, so the code can't work for them.
 */
@Slf4j
@Component
public class ReviewAccountCodes {

	private final ReviewAccount account;

	private final StaffRepository staff;

	private final MembershipService memberships;

	private final RateLimiter rateLimiter;

	/** Hand-written (not {@code @RequiredArgsConstructor}) so a wrong setting stops startup. */
	public ReviewAccountCodes(ReviewAccount account, StaffRepository staff, MembershipService memberships, RateLimiter rateLimiter) {
		account.requireValid();
		this.account = account;
		this.staff = staff;
		this.memberships = memberships;
		this.rateLimiter = rateLimiter;
	}

	/**
	 * Whether the fixed code works for this (normalized) email now. Never for staff, a Business user or
	 * someone with a pending Business invite: they get the normal emailed codes.
	 */
	Mono<Boolean> appliesTo(String email) {
		if (!this.account.is(email)) {
			return Mono.just(false);
		}
		return this.staff.findByEmail(email).hasElement()
			.flatMap(isStaff -> isStaff ? Mono.just(true) : this.memberships.isBusinessEmail(email))
			.map(refused -> {
				if (refused) {
					log.warn("The app.review-account email belongs to staff or a Business: its fixed code is off, codes are emailed");
				}
				return !refused;
			});
	}

	/**
	 * Checks the fixed code: 401 {@code /problems/invalid-code} when wrong. Only wrong codes count: after
	 * 5 in an hour from one address, every code from there is 429 {@code /problems/rate-limited}. Other
	 * addresses are not affected, so a stranger can't lock the reviewer out.
	 */
	Mono<Void> check(String code, String clientIp) {
		SignInBudget budget = SignInBudget.REVIEW_CODE_WRONG;
		String key = budget.keyPrefix + network(clientIp);
		// Counted before comparing (and given back when right), so many tries at once can't pass the limit.
		return this.rateLimiter.check(key, budget.perHour, SignInBudget.WINDOW)
			.then(Mono.defer(() -> MessageDigest.isEqual(code.getBytes(StandardCharsets.UTF_8),
					this.account.code().getBytes(StandardCharsets.UTF_8)) ? this.rateLimiter.giveBack(key, SignInBudget.WINDOW)
							: Mono.error(new ApiException(ErrorCode.INVALID_CODE))));
	}

	/** The address itself, or the /64 of an IPv6 one: a single connection has all addresses of its /64. */
	private static String network(String clientIp) {
		try {
			return (InetAddress.ofLiteral(clientIp) instanceof Inet6Address v6)
					? HexFormat.of().formatHex(Arrays.copyOf(v6.getAddress(), 8)) : clientIp;
		}
		catch (IllegalArgumentException _) {
			return clientIp;
		}
	}

}
