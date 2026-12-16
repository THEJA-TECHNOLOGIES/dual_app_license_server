package app.dual.dual_license_server.common.security;

import java.nio.charset.StandardCharsets;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import reactor.core.publisher.Mono;

/** Writes RFC 9457 problem details from security filters, before any controller runs. */
final class ProblemResponses {

	private ProblemResponses() {
	}

	static Mono<Void> write(ServerHttpResponse response, HttpStatus status, String detail) {
		// Fixed text only (never request data), so plain formatting needs no JSON escaping.
		String body = """
				{"type":"about:blank","title":"%s","status":%d,"detail":"%s"}"""
			.formatted(status.getReasonPhrase(), status.value(), detail);
		response.setStatusCode(status);
		response.getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);
		return response.writeWith(Mono.just(response.bufferFactory().wrap(body.getBytes(StandardCharsets.UTF_8))));
	}

}
