package app.dual.dual_license_server.device;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import reactor.test.StepVerifier;

import app.dual.dual_license_server.TestcontainersConfiguration;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.device.Device.Platform;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class DeviceServiceTests {

	@Autowired
	DeviceService service;

	@Autowired
	DeviceRepository devices;

	static DeviceInfo install(String installId) {
		return new DeviceInfo(installId, Platform.ANDROID, "Pixel 9", "3.0.0");
	}

	@Test
	void sameInstallSigningInTwiceReusesTheDevice() {
		String userId = Ids.newId();
		Device first = this.service.registerOrReuse(userId, "free", install("a")).block();
		Device second = this.service.registerOrReuse(userId, "free", new DeviceInfo("a", Platform.ANDROID, "Pixel 9", "3.1.0")).block();

		assertThat(second.id()).isEqualTo(first.id());
		assertThat(second.appVersion()).isEqualTo("3.1.0");
		StepVerifier.create(this.devices.findByUserIdAndRevokedAtIsNullOrderByCreatedAtAsc(userId).count())
			.expectNext(1L)
			.verifyComplete();
	}

	@Test
	void freeUsersSecondInstallIsRefusedWithTheExistingDeviceListed() {
		String userId = Ids.newId();
		Device first = this.service.registerOrReuse(userId, "free", install("a")).block();

		StepVerifier.create(this.service.registerOrReuse(userId, "free", install("b")))
			.expectErrorSatisfies(ex -> {
				assertThat(ex).isInstanceOf(DeviceLimitException.class);
				DeviceLimitException limit = (DeviceLimitException) ex;
				assertThat(limit.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
				assertThat(limit.getBody().getType()).isEqualTo(DeviceLimitException.TYPE);
				assertThat(limit.devices()).extracting(DeviceLimitException.DeviceSummary::id).containsExactly(first.id());
			})
			.verify();
		StepVerifier.create(this.devices.findByUserIdAndInstallId(userId, "b")).verifyComplete();
	}

	@Test
	void plusUserGetsTwoDevicesThenTheLimit() {
		String userId = Ids.newId();
		this.service.registerOrReuse(userId, "plus", install("a")).block();
		this.service.registerOrReuse(userId, "plus", install("b")).block();

		StepVerifier.create(this.service.registerOrReuse(userId, "plus", install("c")))
			.expectError(DeviceLimitException.class)
			.verify();
	}

	@Test
	void removedDeviceFreesItsSlotAndCanComeBack() {
		String userId = Ids.newId();
		Device first = this.service.registerOrReuse(userId, "free", install("a")).block();
		this.devices.save(first.revoked(Instant.now())).block();

		Device second = this.service.registerOrReuse(userId, "free", install("b")).block();
		assertThat(second.isActive()).isTrue();

		// The removed install coming back needs a free slot again.
		StepVerifier.create(this.service.registerOrReuse(userId, "free", install("a")))
			.expectError(DeviceLimitException.class)
			.verify();
	}

	@Test
	void unknownPlanGetsTheFreeLimit() {
		String userId = Ids.newId();
		this.service.registerOrReuse(userId, "mystery", install("a")).block();
		StepVerifier.create(this.service.registerOrReuse(userId, "mystery", install("b")))
			.expectError(DeviceLimitException.class)
			.verify();
	}

}
