package app.dual.dual_license_server.common.security;

import java.net.URI;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/** 401 {@code /problems/invalid-refresh-token}: unknown or expired refresh token. */
public class InvalidRefreshTokenException extends ErrorResponseException {

	public static final URI TYPE = URI.create("/problems/invalid-refresh-token");

	public InvalidRefreshTokenException() {
		super(HttpStatus.UNAUTHORIZED, problem(), null);
	}

	private static ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, "Sign in again.");
		problem.setType(TYPE);
		problem.setTitle("Invalid refresh token");
		return problem;
	}

}
