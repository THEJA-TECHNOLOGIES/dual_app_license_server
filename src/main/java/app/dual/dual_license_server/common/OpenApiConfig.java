package app.dual.dual_license_server.common;

import java.util.List;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import org.springframework.context.annotation.Bean;
import org.springdoc.core.utils.SpringDocUtils;
import org.springframework.context.annotation.Configuration;

import app.dual.dual_license_server.common.web.ClientAddress;

/**
 * The OpenAPI document's header and the bearer scheme behind Swagger UI's Authorize button.
 * Served only when springdoc is enabled (not under profile prod).
 */
@Configuration(proxyBeanMethods = false)
public class OpenApiConfig {

	/** Name of the security scheme that protected endpoints reference. */
	public static final String BEARER = "bearer-jwt";

	/** Media type of every error response. */
	public static final String PROBLEM_JSON = "application/problem+json";

	static {
		// The caller's IP is resolved from the request, not sent by the client.
		SpringDocUtils.getConfig().addAnnotationsToIgnore(ClientAddress.class);
	}

	@Bean
	OpenAPI openApi() {
		return new OpenAPI()
			.info(new Info().title("Dual App License Server")
				.version("v1")
				.description("Sign-in, devices, signed offline licenses, account sync and billing for Dual App. "
						+ "Every error is RFC 9457 problem details (`application/problem+json`) whose `type` "
						+ "names the case, e.g. `/problems/device-limit`."))
			// A relative server keeps the document (and docs/openapi.yaml) independent of host and port.
			.servers(List.of(new Server().url("/")))
			.components(new Components().addSecuritySchemes(BEARER,
					new SecurityScheme().type(SecurityScheme.Type.HTTP)
						.scheme("bearer")
						.bearerFormat("JWT")
						.description("The `accessToken` from a sign-in or refresh response (ES256, 15 minutes).")));
	}

}
