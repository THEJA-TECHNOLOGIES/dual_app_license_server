package app.dual.dual_license_server.billing;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import app.dual.dual_license_server.auth.AuthTestSupport;

/**
 * Sign in with Apple's token API. An authorization code made by {@link #code} is good for that Apple
 * user, for the client {@code app.dual.test} only.
 */
public final class FakeApple extends FakeHttpServer {

	private static final String CODE = "code-for-";

	/** An authorization code of the Apple user {@code sub}; its refresh token is {@code refresh-<sub>}. */
	public static String code(String sub) {
		return CODE + sub;
	}

	/** The form of a recorded request. */
	public static Map<String, String> form(Request request) {
		return Arrays.stream(request.body().split("&"))
			.map(field -> field.split("=", 2))
			.collect(Collectors.toMap(field -> field[0], field -> URLDecoder.decode(field[1], StandardCharsets.UTF_8)));
	}

	/** The forms sent to {@code /auth/token} or {@code /auth/revoke}. */
	public List<Map<String, String>> forms(String path) {
		return requests("POST", path).stream().map(FakeApple::form).toList();
	}

	@Override
	Reply answer(Request request) {
		Map<String, String> form = form(request);
		if (!"app.dual.test".equals(form.get("client_id"))) {
			return new Reply(400, Map.of("error", "invalid_grant"));
		}
		if (request.path().equals("/auth/revoke")) {
			return new Reply(200, Map.of());
		}
		String code = form.get("code");
		if (!code.startsWith(CODE)) {
			return new Reply(400, Map.of("error", "invalid_grant"));
		}
		String sub = code.substring(CODE.length());
		return new Reply(200, Map.of("access_token", "access", "token_type", "Bearer", "expires_in", 3600, "refresh_token",
				"refresh-" + sub, "id_token", AuthTestSupport.appleToken(sub, null)));
	}

}
