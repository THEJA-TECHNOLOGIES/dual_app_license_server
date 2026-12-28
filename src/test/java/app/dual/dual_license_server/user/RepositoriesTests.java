package app.dual.dual_license_server.user;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DuplicateKeyException;
import reactor.test.StepVerifier;

import app.dual.dual_license_server.TestcontainersConfiguration;
import app.dual.dual_license_server.auth.OtpCode;
import app.dual.dual_license_server.auth.OtpCodeRepository;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.common.security.RefreshToken;
import app.dual.dual_license_server.common.security.RefreshTokenRepository;
import app.dual.dual_license_server.device.Device;
import app.dual.dual_license_server.device.Device.Platform;
import app.dual.dual_license_server.device.DeviceRepository;
import app.dual.dual_license_server.user.Identity.Provider;

/** Round-trips each document through MongoDB and checks the unique indexes hold. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class RepositoriesTests {

	// MongoDB stores milliseconds.
	static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.MILLIS);

	@Autowired
	UserRepository users;

	@Autowired
	IdentityRepository identities;

	@Autowired
	DeviceRepository devices;

	@Autowired
	RefreshTokenRepository refreshTokens;

	@Autowired
	OtpCodeRepository otpCodes;

	@Test
	void userByEmailAndUniqueEmail() {
		String email = Ids.newId() + "@example.com";
		User user = new User(Ids.newId(), email, User.Status.ACTIVE, "free", NOW, null, null, null, null, null, null, null, null, null);

		StepVerifier.create(this.users.insert(user).then(this.users.findByEmail(email)))
			.expectNext(user)
			.verifyComplete();
		StepVerifier.create(this.users.insert(new User(Ids.newId(), email, User.Status.ACTIVE, "free", NOW, null, null, null, null, null, null, null, null, null)))
			.expectError(DuplicateKeyException.class)
			.verify();
	}

	@Test
	void identityByProviderAndSubjectAndUniqueness() {
		String userId = Ids.newId();
		String sub = "google-" + Ids.newId();
		Identity identity = new Identity(Ids.newId(), userId, Provider.GOOGLE, sub, NOW);

		StepVerifier.create(this.identities.insert(identity).then(this.identities.findByProviderAndSubject(Provider.GOOGLE, sub)))
			.expectNext(identity)
			.verifyComplete();
		StepVerifier.create(this.identities.existsByUserIdAndProvider(userId, Provider.GOOGLE)).expectNext(true).verifyComplete();
		StepVerifier.create(this.identities.existsByUserIdAndProvider(userId, Provider.APPLE)).expectNext(false).verifyComplete();
		StepVerifier.create(this.identities.insert(new Identity(Ids.newId(), Ids.newId(), Provider.GOOGLE, sub, NOW)))
			.expectError(DuplicateKeyException.class)
			.verify();
	}

	@Test
	void deviceQueriesAndUniqueInstallPerUser() {
		String userId = Ids.newId();
		Device active = new Device(Ids.newId(), userId, "install-a", Platform.ANDROID, "Pixel 9", "3.0.0", NOW, NOW, null, null, null, null, null);
		Device revoked = new Device(Ids.newId(), userId, "install-b", Platform.IOS, "iPhone", "3.0.0", NOW.plusMillis(1), NOW, NOW, null, null, null, null);

		StepVerifier.create(this.devices.insert(active).then(this.devices.insert(revoked))
				.thenMany(this.devices.findByUserIdAndRevokedAtIsNullOrderByCreatedAtAsc(userId)))
			.expectNext(active)
			.verifyComplete();
		StepVerifier.create(this.devices.findByUserIdAndInstallId(userId, "install-b")).expectNext(revoked).verifyComplete();
		StepVerifier.create(this.devices.findByIdAndUserId(active.id(), Ids.newId())).verifyComplete();
		StepVerifier.create(this.devices.insert(new Device(Ids.newId(), userId, "install-a", Platform.ANDROID, null, null, NOW, NOW, null, null, null, null, null)))
			.expectError(DuplicateKeyException.class)
			.verify();
	}

	@Test
	void refreshTokenByHashAndOtpCode() {
		RefreshToken token = new RefreshToken(Ids.newId(), Ids.newId(), Ids.newId(), Ids.newId(), "hash-" + Ids.newId(),
				NOW, NOW.plus(60, ChronoUnit.DAYS), null, null);
		StepVerifier.create(this.refreshTokens.insert(token).then(this.refreshTokens.findByTokenHash(token.tokenHash())))
			.expectNext(token)
			.verifyComplete();

		OtpCode code = new OtpCode("email-hash-" + Ids.newId(), "code-hash", 0, NOW.plus(10, ChronoUnit.MINUTES),
				app.dual.dual_license_server.auth.SignInIntent.SIGN_UP);
		StepVerifier.create(this.otpCodes.save(code).then(this.otpCodes.findById(code.id())))
			.assertNext(found -> assertThat(found).isEqualTo(code))
			.verifyComplete();
	}

}
