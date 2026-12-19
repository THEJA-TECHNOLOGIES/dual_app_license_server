package app.dual.dual_license_server.admin;

import java.time.Clock;
import java.time.Duration;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpCookie;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.admin.dto.response.AdminSessionResponse;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.common.security.CorsProperties;

/**
 * The Theja Admin refresh token as an HttpOnly cookie ({@code SameSite=Strict},
 * {@code Path=/admin/v1/auth}, host-only), used by the controller only, so the service stays free
 * of HTTP. The cookie endpoints (refresh, logout) also need an allowed {@code Origin} and the
 * {@code X-Theja-Admin: 1} header (which forces a CORS preflight). The value is never logged.
 */
@Component
@RequiredArgsConstructor
class AdminRefreshCookie {

	static final String PATH = "/admin/v1/auth";

	static final String GUARD_HEADER = "X-Theja-Admin";

	private final AdminProperties properties;

	private final CorsProperties cors;

	private final Clock clock;

	String name() {
		return this.properties.cookieSecure() ? "__Secure-theja_admin_rt" : "theja_admin_rt";
	}

	/**
	 * The refresh token from the cookie, or empty. Errors with 403 {@code /problems/forbidden}
	 * unless the request has an allowed {@code Origin} and {@code X-Theja-Admin: 1}.
	 */
	Mono<String> read(ServerHttpRequest request) {
		String origin = request.getHeaders().getOrigin();
		if (origin == null || !this.cors.allowedOrigins().contains(origin)
				|| !"1".equals(request.getHeaders().getFirst(GUARD_HEADER))) {
			return Mono.error(new ApiException(ErrorCode.ADMIN_COOKIE_REQUEST_REFUSED));
		}
		HttpCookie cookie = request.getCookies().getFirst(name());
		return (cookie == null || cookie.getValue().isBlank()) ? Mono.empty() : Mono.just(cookie.getValue());
	}

	/** Sets the cookie; it lives until the session's absolute end, never longer. */
	AdminSessionResponse set(ServerHttpResponse response, AdminSession session) {
		Duration left = Duration.between(this.clock.instant(), session.expiresAt());
		response.addCookie(cookie(session.refreshToken(), left.isNegative() ? Duration.ZERO : left));
		return session.response();
	}

	/** Clears the cookie on this response. */
	void clear(ServerHttpResponse response) {
		response.addCookie(cleared());
	}

	/** A 401 {@code /problems/admin-session-expired} that also clears the cookie. */
	ApiException sessionExpired() {
		return new ApiException(ErrorCode.ADMIN_SESSION_EXPIRED).withHeader(HttpHeaders.SET_COOKIE, cleared().toString());
	}

	private ResponseCookie cleared() {
		return cookie("", Duration.ZERO);
	}

	private ResponseCookie cookie(String value, Duration maxAge) {
		return ResponseCookie.from(name(), value)
			.httpOnly(true)
			.secure(this.properties.cookieSecure())
			.sameSite("Strict")
			.path(PATH)
			.maxAge(maxAge)
			.build();
	}

}
