package app.dual.dual_license_server.common.web;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.reactive.config.WebFluxConfigurer;
import org.springframework.web.reactive.result.method.annotation.ArgumentResolverConfigurer;

/** WebFlux additions on top of Spring Boot's defaults (no {@code @EnableWebFlux}). */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class WebConfig implements WebFluxConfigurer {

	private final ClientAddressArgumentResolver clientAddressResolver;

	@Override
	public void configureArgumentResolvers(ArgumentResolverConfigurer configurer) {
		configurer.addCustomResolver(this.clientAddressResolver);
	}

}
