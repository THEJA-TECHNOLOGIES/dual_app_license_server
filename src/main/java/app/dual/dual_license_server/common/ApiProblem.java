package app.dual.dual_license_server.common;

import java.net.URI;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/** Builds RFC 9457 errors with a stable {@code type}. Details are fixed text, never request data. */
public final class ApiProblem {

	private ApiProblem() {
	}

	public static ErrorResponseException of(HttpStatus status, String type, String title, String detail) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
		problem.setType(URI.create(type));
		problem.setTitle(title);
		return new ErrorResponseException(status, problem, null);
	}

}
