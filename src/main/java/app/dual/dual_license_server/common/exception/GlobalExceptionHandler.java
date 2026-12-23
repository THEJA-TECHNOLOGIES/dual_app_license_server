package app.dual.dual_license_server.common.exception;

import java.util.List;
import java.util.Map;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.bind.support.WebExchangeBindException;
import org.springframework.web.reactive.result.method.annotation.ResponseEntityExceptionHandler;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Turns every controller error into RFC 9457 problem details: {@link ApiException} by its
 * {@link ErrorCode}, framework errors (bad JSON, 404, 405, ...) by the base class, validation
 * errors with a list of invalid fields, and anything else into an opaque 500. Replaces Spring
 * Boot's problem-details handler ({@code spring.webflux.problemdetails.enabled: false}).
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

	@ExceptionHandler(ApiException.class)
	Mono<ResponseEntity<ProblemDetail>> handleApiException(ApiException ex, ServerWebExchange exchange) {
		log.warn("[API] ! {} {} -> {} {} ({})", exchange.getRequest().getMethod(), exchange.getRequest().getPath(),
				ex.getCode().getStatus().value(), ex.getCode().getType(), ex.getMessage());
		return Mono.just(ResponseEntity.status(ex.getCode().getStatus()).headers(ex.getHeaders()).body(ex.toProblemDetail()));
	}

	/**
	 * Security refusals raised inside a handler (e.g. method security such as
	 * {@code @PreAuthorize}) reach this advice, not the security filter's entry points; answer them
	 * as those do instead of letting the catch-all turn them into a 500.
	 */
	@ExceptionHandler(AuthenticationException.class)
	Mono<ResponseEntity<ProblemDetail>> handleAuthentication(AuthenticationException ex, ServerWebExchange exchange) {
		return handleApiException(new ApiException(ErrorCode.UNAUTHORIZED), exchange);
	}

	@ExceptionHandler(AccessDeniedException.class)
	Mono<ResponseEntity<ProblemDetail>> handleAccessDenied(AccessDeniedException ex, ServerWebExchange exchange) {
		return handleApiException(new ApiException(ErrorCode.FORBIDDEN), exchange);
	}

	/** Unknown failures: logged with the stack trace, answered without the exception message. */
	@ExceptionHandler(Exception.class)
	Mono<ResponseEntity<ProblemDetail>> handleUnexpected(Exception ex, ServerWebExchange exchange) {
		log.error("Unhandled error on {} {}", exchange.getRequest().getMethod(), exchange.getRequest().getPath(), ex);
		return Mono.just(ResponseEntity.status(ErrorCode.INTERNAL_ERROR.getStatus())
			.body(new ApiException(ErrorCode.INTERNAL_ERROR).toProblemDetail()));
	}

	/** 400 for an invalid body: names each invalid field and the rule it broke, never the value. */
	@Override
	protected Mono<ResponseEntity<Object>> handleWebExchangeBindException(WebExchangeBindException ex,
			HttpHeaders headers, HttpStatusCode status, ServerWebExchange exchange) {
		ProblemDetail body = ex.getBody();
		List<Map<String, String>> errors = ex.getFieldErrors()
			.stream()
			.map(error -> Map.of("field", error.getField(), "message", String.valueOf(error.getDefaultMessage())))
			.toList();
		body.setProperty("errors", errors);
		return handleExceptionInternal(ex, body, headers, status, exchange);
	}

}
