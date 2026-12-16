package app.dual.dual_license_server.common.security;

import java.net.URI;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * 401 {@code /problems/token-reused}: a retired refresh token was presented, which suggests
 * it was copied. The whole token family has been revoked.
 */
public class TokenReusedException extends ErrorResponseException {

	public static final URI TYPE = URI.create("/problems/token-reused");

	public TokenReusedException() {
		super(HttpStatus.UNAUTHORIZED, problem(), null);
	}

	private static ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED,
				"This session was ended for security. Sign in again.");
		problem.setType(TYPE);
		problem.setTitle("Refresh token reused");
		return problem;
	}

}
