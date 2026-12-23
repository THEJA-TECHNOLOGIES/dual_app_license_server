package app.dual.dual_license_server.common.web;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.reactive.config.WebFluxConfigurer;
import org.springframework.web.reactive.result.method.annotation.ArgumentResolverConfigurer;
import org.springframework.web.server.WebFilter;

/** WebFlux additions on top of Spring Boot's defaults (no {@code @EnableWebFlux}). */
@Slf4j
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class WebConfig implements WebFluxConfigurer {

	private final ClientAddressArgumentResolver clientAddressResolver;

	/** Logs every HTTP API request and response with status and latency. */
	@Bean
	@Order(Ordered.HIGHEST_PRECEDENCE)
	WebFilter apiLoggingFilter() {
		return (exchange, chain) -> {
			String method = exchange.getRequest().getMethod().name();
			String path = exchange.getRequest().getPath().value();
			long startNanos = System.nanoTime();
			log.info("[API] -> {} {}", method, path);
			return chain.filter(exchange).doFinally(signal -> {
				long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000;
				HttpStatusCode status = exchange.getResponse().getStatusCode();
				int code = (status != null) ? status.value() : 0;
				log.info("[API] <- {} {} status={} ({} ms) [{}]", method, path, code, elapsedMs, signal);
			});
		};
	}

	/** Puts the caller's IP in the Reactor context under {@link ClientAddress#CONTEXT_KEY}. */
	@Bean
	WebFilter clientAddressContext() {
		return (exchange, chain) -> chain.filter(exchange)
			.contextWrite(context -> context.put(ClientAddress.CONTEXT_KEY, this.clientAddressResolver.of(exchange.getRequest())));
	}

	@Override
	public void configureArgumentResolvers(ArgumentResolverConfigurer configurer) {
		configurer.addCustomResolver(this.clientAddressResolver);
	}

}
