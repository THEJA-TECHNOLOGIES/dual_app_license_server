package app.dual.dual_license_server.common.ratelimit;

import java.net.URI;
import java.time.Duration;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/** 429 problem detail ({@code /problems/rate-limited}) with a {@code Retry-After} header in seconds. */
public class RateLimitedException extends ErrorResponseException {

	public static final URI TYPE = URI.create("/problems/rate-limited");

	public RateLimitedException(Duration retryAfter) {
		super(HttpStatus.TOO_MANY_REQUESTS, problem(), null);
		getHeaders().set(HttpHeaders.RETRY_AFTER, Long.toString(Math.max(1, retryAfter.toSeconds())));
	}

	private static ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, "Too many requests. Try again later.");
		problem.setType(TYPE);
		problem.setTitle("Too Many Requests");
		return problem;
	}

}
