package app.dual.dual_license_server.auth;

import java.security.KeyFactory;
import java.security.interfaces.ECPrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;

/**
 * Sign in with Apple's token API over a non-blocking {@code WebClient}. Each call carries a client
 * secret: a 5-minute ES256 JWT signed with our key ({@link AppleProperties}). Errors name only the
 * HTTP status and Apple's error code, never a code, token or secret.
 */
@Component
public class AppleAuthClient {

	private static final String AUDIENCE = "https://appleid.apple.com";

	private static final Duration SECRET_TTL = Duration.ofMinutes(5);

	/** What Apple gave for an authorization code: the refresh token and the {@code sub} of its Apple user. */
	record Tokens(String refreshToken, String subject) {
	}

	private final AppleProperties properties;

	private final Clock clock;

	private final WebClient web;

	/** Null while the feature is off. */
	private final ECDSASigner signer;

	/** Hand-written (not {@code @RequiredArgsConstructor}) so an unreadable key stops startup. */
	public AppleAuthClient(AppleProperties properties, Clock clock) {
		this.properties = properties;
		this.clock = clock;
		this.web = WebClient.builder().baseUrl(properties.baseUrl()).build();
		this.signer = properties.enabled() ? signer(properties.privateKey()) : null;
	}

	boolean enabled() {
		return this.signer != null;
	}

	/** {@code POST /auth/token}: an authorization code works once, within 5 minutes, for the client it was issued to. */
	Mono<Tokens> exchange(String authorizationCode, String clientId) {
		return Mono.defer(() -> {
			MultiValueMap<String, String> form = form(clientId);
			form.add("grant_type", "authorization_code");
			form.add("code", authorizationCode);
			return post("/auth/token", form).bodyToMono(JsonNode.class)
				.timeout(this.properties.responseTimeout())
				.map(AppleAuthClient::tokens);
		});
	}

	/** {@code POST /auth/revoke}: ends the user's Sign in with Apple authorization for the client. */
	Mono<Void> revoke(String refreshToken, String clientId) {
		return Mono.defer(() -> {
			MultiValueMap<String, String> form = form(clientId);
			form.add("token", refreshToken);
			form.add("token_type_hint", "refresh_token");
			return post("/auth/revoke", form).toBodilessEntity().timeout(this.properties.responseTimeout()).then();
		});
	}

	private WebClient.ResponseSpec post(String path, MultiValueMap<String, String> form) {
		return this.web.post().uri(path).body(BodyInserters.fromFormData(form)).retrieve()
			.onStatus(HttpStatusCode::isError, AppleAuthClient::refusal);
	}

	private static Mono<Throwable> refusal(ClientResponse response) {
		return response.bodyToMono(JsonNode.class)
			.map(body -> body.path("error").asString(""))
			.onErrorReturn("")
			.defaultIfEmpty("")
			.map(error -> new IllegalStateException("Apple answered " + response.statusCode().value() + " " + error));
	}

	/** The ID token comes straight from Apple over TLS, so its signature needs no check here. */
	private static Tokens tokens(JsonNode body) {
		String refreshToken = body.path("refresh_token").asString("");
		try {
			String subject = SignedJWT.parse(body.path("id_token").asString("")).getJWTClaimsSet().getSubject();
			if (!refreshToken.isEmpty() && subject != null) {
				return new Tokens(refreshToken, subject);
			}
		}
		catch (ParseException _) {
			// Falls through: the parser's message could quote the token.
		}
		throw new IllegalStateException("Apple's answer has no refresh token or no readable ID token");
	}

	private MultiValueMap<String, String> form(String clientId) {
		MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
		form.add("client_id", clientId);
		form.add("client_secret", clientSecret(clientId));
		return form;
	}

	private String clientSecret(String clientId) {
		Instant now = this.clock.instant();
		JWTClaimsSet claims = new JWTClaimsSet.Builder().issuer(this.properties.teamId().trim())
			.subject(clientId)
			.audience(AUDIENCE)
			.issueTime(Date.from(now))
			.expirationTime(Date.from(now.plus(SECRET_TTL)))
			.build();
		SignedJWT secret = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.ES256).keyID(this.properties.keyId().trim()).build(),
				claims);
		try {
			secret.sign(this.signer);
		}
		catch (JOSEException ex) {
			throw new IllegalStateException("Could not sign Apple's client secret", ex);
		}
		return secret.serialize();
	}

	/**
	 * Reads the .p8 text. An env file holds one line per value, so line breaks may also be written as
	 * {@code \n} or left out, and the BEGIN and END lines are optional.
	 */
	private static ECDSASigner signer(String privateKey) {
		String base64 = privateKey.replaceAll("-----[A-Z ]+-----", "").replace("\\n", "").replaceAll("[\\s\"']", "");
		try {
			ECPrivateKey key = (ECPrivateKey) KeyFactory.getInstance("EC")
				.generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(base64)));
			ECDSASigner signer = new ECDSASigner(key);
			if (signer.supportedJWSAlgorithms().contains(JWSAlgorithm.ES256)) {
				return signer;
			}
		}
		catch (Exception _) {
			// No cause below: its message could carry part of the key.
		}
		throw new IllegalStateException(
				"APP_APPLE_PRIVATE_KEY (app.apple.private-key) is not a Sign in with Apple key: use the text of the .p8 file");
	}

}
