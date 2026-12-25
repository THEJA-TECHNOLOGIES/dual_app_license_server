package app.dual.dual_license_server.common;

import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.SpringApplication;
import org.springframework.mock.env.MockEnvironment;

/** Production doesn't start without a Razorpay or RevenueCat setting, and says which one. */
class RequiredBillingSettingsTests {

	@ParameterizedTest
	@CsvSource({ "app.razorpay.key-id, APP_RAZORPAY_KEY_ID", "app.razorpay.key-secret, APP_RAZORPAY_KEY_SECRET",
			"app.razorpay.webhook-secret, APP_RAZORPAY_WEBHOOK_SECRET", "app.revenuecat.secret-key, APP_REVENUECAT_SECRET_KEY",
			"app.revenuecat.project-id, APP_REVENUECAT_PROJECT_ID", "app.revenuecat.webhook-auth, APP_REVENUECAT_WEBHOOK_AUTH" })
	void aMissingSettingIsNamed(String property, String envVar) {
		MockEnvironment env = RequiredProductionSettingsTests.prodWithAllButDataKey().withProperty("app.data-key", "x")
			.withProperty(property, "");
		assertThatIllegalStateException()
			.isThrownBy(() -> new RequiredProductionSettings().postProcessEnvironment(env, new SpringApplication()))
			.withMessageContaining(envVar)
			.withMessageNotContaining("APP_DATA_KEY");
	}

}
