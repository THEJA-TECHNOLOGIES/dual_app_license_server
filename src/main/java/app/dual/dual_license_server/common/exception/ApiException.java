package app.dual.dual_license_server.common.exception;

import java.util.LinkedHashMap;
import java.util.Map;

import lombok.Getter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ProblemDetail;

/**
 * An expected API error: an {@link ErrorCode}, optionally a more specific detail, extra problem
 * properties (e.g. {@code pendingSignIn}) and response headers (e.g. {@code Retry-After}).
 * Rendered by {@link GlobalExceptionHandler}. No stack trace: these are normal outcomes.
 */
@Getter
public class ApiException extends RuntimeException {

	private final ErrorCode code;

	private final String detail;

	private final Map<String, Object> properties = new LinkedHashMap<>();

	private final HttpHeaders headers = new HttpHeaders();

	public ApiException(ErrorCode code) {
		this(code, code.getDetail());
	}

	public ApiException(ErrorCode code, String detail) {
		super(code.name(), null, false, false);
		this.code = code;
		this.detail = detail;
	}

	/** Adds a problem property (a top-level field of the JSON body). */
	public ApiException with(String name, Object value) {
		this.properties.put(name, value);
		return this;
	}

	public ApiException withHeader(String name, String value) {
		this.headers.set(name, value);
		return this;
	}

	/** True when {@code error} is an {@code ApiException} with this code. */
	public static boolean is(Throwable error, ErrorCode code) {
		return error instanceof ApiException api && api.code == code;
	}

	public ProblemDetail toProblemDetail() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(this.code.getStatus(), this.detail);
		problem.setType(this.code.typeUri());
		problem.setTitle(this.code.getTitle());
		this.properties.forEach(problem::setProperty);
		return problem;
	}

}
