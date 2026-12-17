package app.dual.dual_license_server.common.security;

import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.http.HttpMethod;

/**
 * Which paths {@link SecurityConfig} opens ({@code app.security.*} in application.yaml). Health is
 * always open; docs paths only while springdoc is enabled; everything not listed needs a token.
 *
 * @param publicPaths open without a token, e.g. {@code /v1/auth/**}
 * @param authenticatedPaths need a token even inside a public pattern, e.g. {@code POST /v1/auth/logout}
 * @param docsPaths OpenAPI document and Swagger UI
 */
@ConfigurationProperties("app.security")
public record SecurityProperties(@DefaultValue List<String> publicPaths,
		@DefaultValue List<MethodPath> authenticatedPaths, @DefaultValue List<String> docsPaths) {

	/** An HTTP method (e.g. {@code POST}) and an Ant-style path pattern. */
	public record MethodPath(String method, String pattern) {

		public HttpMethod httpMethod() {
			return HttpMethod.valueOf(this.method.toUpperCase(java.util.Locale.ROOT));
		}

	}

}
