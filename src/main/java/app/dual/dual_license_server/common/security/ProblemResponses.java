package app.dual.dual_license_server.common.security;

import java.nio.charset.StandardCharsets;

import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.common.exception.ErrorCode;

/** Writes problem details from the security filter chain, which runs before any controller advice. */
public final class ProblemResponses {

	private ProblemResponses() {
	}

	public static Mono<Void> write(ServerHttpResponse response, ErrorCode code) {
		// Fixed text from ErrorCode only (never request data), so plain formatting needs no JSON escaping.
		String body = """
				{"type":"%s","title":"%s","status":%d,"detail":"%s"}"""
			.formatted(code.getType(), code.getTitle(), code.getStatus().value(), code.getDetail());
		response.setStatusCode(code.getStatus());
		response.getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);
		return response.writeWith(Mono.just(response.bufferFactory().wrap(body.getBytes(StandardCharsets.UTF_8))));
	}

}
