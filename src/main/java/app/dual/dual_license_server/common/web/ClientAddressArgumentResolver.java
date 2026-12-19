package app.dual.dual_license_server.common.web;

import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;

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
 * Resolves {@link ClientAddress} parameters (and the request context's client address, used by
 * rate limits, audit and staff sessions). With {@code app.trust-proxy=true} (the app runs behind
 * our own proxies) it takes the {@code X-Forwarded-For} entry our proxy added: the
 * {@code app.trusted-proxy-hops}-th from the right (default 1, the last). Entries before it are
 * written by the caller and ignored; with fewer entries than hops, or without trust-proxy, the
 * socket address is used.
 */
@Component
@RequiredArgsConstructor
public class ClientAddressArgumentResolver implements HandlerMethodArgumentResolver {

	@Value("${app.trust-proxy:false}")
	private final boolean trustProxy;

	@Value("${app.trusted-proxy-hops:1}")
	private final int trustedProxyHops;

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
		if (this.trustProxy && this.trustedProxyHops >= 1) {
			List<String> entries = new ArrayList<>();
			for (String header : request.getHeaders().getOrEmpty("X-Forwarded-For")) {
				for (String entry : header.split(",")) {
					if (!entry.isBlank()) {
						entries.add(entry.trim());
					}
				}
			}
			if (entries.size() >= this.trustedProxyHops) {
				return entries.get(entries.size() - this.trustedProxyHops);
			}
		}
		InetSocketAddress remote = request.getRemoteAddress();
		return (remote != null && remote.getAddress() != null) ? remote.getAddress().getHostAddress() : "unknown";
	}

}
