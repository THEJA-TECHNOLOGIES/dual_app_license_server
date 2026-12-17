package app.dual.dual_license_server.common.exception;

import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/**
 * The advice on its own, against a controller that throws: security refusals raised in a handler
 * (as method security does) keep their 401/403 instead of becoming a 500.
 */
class GlobalExceptionHandlerTests {

	@RestController
	static class ThrowingController {

		@GetMapping("/denied")
		Mono<String> denied() {
			return Mono.error(new AccessDeniedException("internal reason"));
		}

		@GetMapping("/unauthenticated")
		Mono<String> unauthenticated() {
			return Mono.error(new BadCredentialsException("internal reason"));
		}

		@GetMapping("/boom")
		Mono<String> boom() {
			return Mono.error(new IllegalStateException("internal reason"));
		}

	}

	WebTestClient client = WebTestClient.bindToController(new ThrowingController())
		.controllerAdvice(new GlobalExceptionHandler())
		.build();

	@Test
	void accessDeniedIs403() {
		this.client.get().uri("/denied").exchange()
			.expectStatus().isForbidden()
			.expectBody()
			.jsonPath("$.type").isEqualTo(ErrorCode.FORBIDDEN.getType())
			.jsonPath("$.title").isEqualTo(ErrorCode.FORBIDDEN.getTitle())
			.jsonPath("$.detail").isEqualTo(ErrorCode.FORBIDDEN.getDetail());
	}

	@Test
	void authenticationExceptionIs401() {
		this.client.get().uri("/unauthenticated").exchange()
			.expectStatus().isUnauthorized()
			.expectBody()
			.jsonPath("$.type").isEqualTo(ErrorCode.UNAUTHORIZED.getType())
			.jsonPath("$.detail").isEqualTo(ErrorCode.UNAUTHORIZED.getDetail());
	}

	@Test
	void otherExceptionsAreAnOpaque500() {
		this.client.get().uri("/boom").exchange()
			.expectStatus().is5xxServerError()
			.expectBody()
			.jsonPath("$.detail").isEqualTo(ErrorCode.INTERNAL_ERROR.getDetail());
	}

}
