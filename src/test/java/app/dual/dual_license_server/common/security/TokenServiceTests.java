package app.dual.dual_license_server.common.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.crypto.ECDSAVerifier;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import reactor.test.StepVerifier;

import app.dual.dual_license_server.TestcontainersConfiguration;
import app.dual.dual_license_server.common.Hashes;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.user.User.Edition;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class TokenServiceTests {

	@Autowired
	TokenService tokens;

	@Autowired
	SigningKeys keys;

	@Autowired
	RefreshTokenRepository refreshTokens;

	@Test
	void accessTokenHasEs256KidAndClaimsAndLasts15Minutes() throws Exception {
		AccessToken token = this.tokens.issueAccessToken("user-1", "device-1", "plus", Edition.PERSONAL);
		SignedJWT jwt = SignedJWT.parse(token.value());

		assertThat(jwt.getHeader().getAlgorithm()).isEqualTo(JWSAlgorithm.ES256);
		assertThat(jwt.getHeader().getKeyID()).isEqualTo(this.keys.keyId());
		assertThat(jwt.verify(new ECDSAVerifier(this.keys.publicKey()))).isTrue();
		var claims = jwt.getJWTClaimsSet();
		assertThat(claims.getSubject()).isEqualTo("user-1");
		assertThat(claims.getStringClaim("did")).isEqualTo("device-1");
		assertThat(claims.getStringClaim("plan")).isEqualTo("plus");
		assertThat(claims.getStringClaim("ed")).isEqualTo("PERSONAL");
		assertThat(claims.getJWTID()).isNotBlank();
		assertThat(Duration.between(claims.getIssueTime().toInstant(), claims.getExpirationTime().toInstant()))
			.isEqualTo(Duration.ofMinutes(15));
	}

	@Test
	void onlyTheHashOfARefreshTokenIsStored() {
		IssuedRefreshToken issued = this.tokens.startFamily(Ids.newId(), Ids.newId()).block();

		StepVerifier.create(this.refreshTokens.findByTokenHash(Hashes.sha256(issued.value())))
			.assertNext(stored -> {
				assertThat(stored.tokenHash()).isNotEqualTo(issued.value());
				assertThat(stored.familyId()).isEqualTo(issued.familyId());
				assertThat(Duration.between(stored.createdAt(), stored.expiresAt())).isEqualTo(Duration.ofDays(60));
			})
			.verifyComplete();
	}

	@Test
	void normalRefreshReturnsANewTokenAndRetiresTheOld() {
		String userId = Ids.newId();
		String deviceId = Ids.newId();
		IssuedRefreshToken first = this.tokens.startFamily(userId, deviceId).block();

		RefreshRotation rotation = this.tokens.rotate(first.value()).block();
		assertThat(rotation.userId()).isEqualTo(userId);
		assertThat(rotation.deviceId()).isEqualTo(deviceId);
		assertThat(rotation.refreshToken().value()).isNotEqualTo(first.value());
		assertThat(rotation.refreshToken().familyId()).isEqualTo(first.familyId());

		StepVerifier.create(this.tokens.rotate(first.value())).expectErrorMatches(ex -> ApiException.is(ex, ErrorCode.TOKEN_REUSED)).verify();
	}

	@Test
	void reuseRevokesTheWholeFamilyIncludingTheNewestToken() {
		IssuedRefreshToken first = this.tokens.startFamily(Ids.newId(), Ids.newId()).block();
		IssuedRefreshToken newest = this.tokens.rotate(first.value()).block().refreshToken();

		StepVerifier.create(this.tokens.rotate(first.value())).expectErrorMatches(ex -> ApiException.is(ex, ErrorCode.TOKEN_REUSED)).verify();
		StepVerifier.create(this.tokens.rotate(newest.value())).expectErrorMatches(ex -> ApiException.is(ex, ErrorCode.TOKEN_REUSED)).verify();
		StepVerifier.create(this.refreshTokens.findByTokenHash(Hashes.sha256(newest.value())))
			.assertNext(token -> assertThat(token.revokedAt()).isNotNull())
			.verifyComplete();
	}

	@Test
	void unknownTokenIsInvalid() {
		StepVerifier.create(this.tokens.rotate("not-a-real-token")).expectErrorMatches(ex -> ApiException.is(ex, ErrorCode.INVALID_REFRESH_TOKEN)).verify();
	}

	@Test
	void expiredTokenIsInvalid() {
		String value = Hashes.randomToken();
		Instant past = Instant.now().minus(Duration.ofDays(61));
		this.refreshTokens.insert(new RefreshToken(Ids.newId(), Ids.newId(), Ids.newId(), Ids.newId(), Hashes.sha256(value),
				past, past.plus(Duration.ofDays(60)), null, null)).block();

		StepVerifier.create(this.tokens.rotate(value)).expectErrorMatches(ex -> ApiException.is(ex, ErrorCode.INVALID_REFRESH_TOKEN)).verify();
	}

	@Test
	void revokeDeviceEndsItsRefreshTokens() {
		String deviceId = Ids.newId();
		IssuedRefreshToken issued = this.tokens.startFamily(Ids.newId(), deviceId).block();

		this.tokens.revokeDevice(deviceId).block();
		StepVerifier.create(this.tokens.rotate(issued.value())).expectErrorMatches(ex -> ApiException.is(ex, ErrorCode.TOKEN_REUSED)).verify();
	}

}
