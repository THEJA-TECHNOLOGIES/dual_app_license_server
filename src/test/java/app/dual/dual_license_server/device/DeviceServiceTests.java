package app.dual.dual_license_server.device;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import reactor.test.StepVerifier;

import app.dual.dual_license_server.TestcontainersConfiguration;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.device.dto.response.DeviceSummaryResponse;
import app.dual.dual_license_server.device.Device.Platform;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
@SuppressWarnings("unchecked")
class DeviceServiceTests {

	@Autowired
	DeviceService service;

	@Autowired
	DeviceRepository devices;

	static DeviceInfo install(String installId) {
		return new DeviceInfo(installId, Platform.ANDROID, "Pixel 9", "3.0.0", "15");
	}

	@Test
	void sameInstallSigningInTwiceReusesTheDevice() {
		String userId = Ids.newId();
		Device first = this.service.registerOrReuse(userId, "free", install("a")).block();
		Device second = this.service.registerOrReuse(userId, "free", new DeviceInfo("a", Platform.ANDROID, "Pixel 9", "3.1.0", "16")).block();

		assertThat(second.id()).isEqualTo(first.id());
		assertThat(first.osVersion()).isEqualTo("15");
		assertThat(second.appVersion()).isEqualTo("3.1.0");
		assertThat(second.osVersion()).isEqualTo("16");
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
				assertThat(ApiException.is(ex, ErrorCode.DEVICE_LIMIT)).isTrue();
				ApiException limit = (ApiException) ex;
				assertThat(limit.getCode().getStatus()).isEqualTo(HttpStatus.CONFLICT);
				assertThat(limit.getProperties()).containsEntry("maxDevices", 1);
				assertThat((List<DeviceSummaryResponse>) limit.getProperties().get("devices"))
					.extracting(DeviceSummaryResponse::id)
					.containsExactly(first.id());
			})
			.verify();
		StepVerifier.create(this.devices.findByUserIdAndInstallId(userId, "b")).verifyComplete();
	}

	@ParameterizedTest
	@ValueSource(strings = { "plus", "pro" })
	void plusAndProHaveNoDeviceLimit(String plan) {
		String userId = Ids.newId();
		for (int i = 0; i < 5; i++) {
			this.service.registerOrReuse(userId, plan, install("install-" + i)).block();
		}
		StepVerifier.create(this.devices.findByUserIdAndRevokedAtIsNullOrderByCreatedAtAsc(userId).count())
			.expectNext(5L)
			.verifyComplete();
	}

	@Test
	void removedDeviceFreesItsSlotAndCanComeBack() {
		String userId = Ids.newId();
		Device first = this.service.registerOrReuse(userId, "free", install("a")).block();
		this.devices.save(first.withRevokedAt(Instant.now())).block();

		Device second = this.service.registerOrReuse(userId, "free", install("b")).block();
		assertThat(second.isActive()).isTrue();

		// The removed install coming back needs a free slot again.
		StepVerifier.create(this.service.registerOrReuse(userId, "free", install("a")))
			.expectErrorMatches(ex -> ApiException.is(ex, ErrorCode.DEVICE_LIMIT))
			.verify();
	}

	@Test
	void unknownPlanGetsTheFreeLimit() {
		String userId = Ids.newId();
		this.service.registerOrReuse(userId, "mystery", install("a")).block();
		StepVerifier.create(this.service.registerOrReuse(userId, "mystery", install("b")))
			.expectErrorMatches(ex -> ApiException.is(ex, ErrorCode.DEVICE_LIMIT))
			.verify();
	}

}
