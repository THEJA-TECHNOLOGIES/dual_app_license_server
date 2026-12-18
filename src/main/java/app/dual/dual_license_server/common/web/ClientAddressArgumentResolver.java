package app.dual.dual_license_server.common.web;

import java.net.InetSocketAddress;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.MethodParameter;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.BindingContext;
import org.springframework.web.reactive.result.method.HandlerMethodArgumentResolver;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Resolves {@link ClientAddress} parameters. Uses the first {@code X-Forwarded-For} entry only
 * when {@code app.trust-proxy=true} (the app runs behind our own proxy); otherwise a client could
 * fake it, so the socket address is used.
 */
@Component
@RequiredArgsConstructor
public class ClientAddressArgumentResolver implements HandlerMethodArgumentResolver {

	@Value("${app.trust-proxy:false}")
	private final boolean trustProxy;

	@Override
	public boolean supportsParameter(MethodParameter parameter) {
		return parameter.hasParameterAnnotation(ClientAddress.class) && parameter.getParameterType() == String.class;
	}

	@Override
	public Mono<Object> resolveArgument(MethodParameter parameter, BindingContext bindingContext,
			ServerWebExchange exchange) {
		return Mono.just(of(exchange.getRequest()));
	}

	public String of(ServerHttpRequest request) {
		if (this.trustProxy) {
			String forwarded = request.getHeaders().getFirst("X-Forwarded-For");
			if (forwarded != null && !forwarded.isBlank()) {
				return forwarded.split(",")[0].trim();
			}
		}
		InetSocketAddress remote = request.getRemoteAddress();
		return (remote != null && remote.getAddress() != null) ? remote.getAddress().getHostAddress() : "unknown";
	}

}
