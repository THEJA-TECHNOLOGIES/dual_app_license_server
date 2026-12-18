package app.dual.dual_license_server.common.web;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.reactive.config.WebFluxConfigurer;
import org.springframework.web.server.WebFilter;
import org.springframework.web.reactive.result.method.annotation.ArgumentResolverConfigurer;

/** WebFlux additions on top of Spring Boot's defaults (no {@code @EnableWebFlux}). */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class WebConfig implements WebFluxConfigurer {

	private final ClientAddressArgumentResolver clientAddressResolver;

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
