package app.dual.dual_license_server.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import app.dual.dual_license_server.admin.StaffRepository;
import app.dual.dual_license_server.business.MembershipService;
import app.dual.dual_license_server.common.ReviewAccount;
import app.dual.dual_license_server.common.ratelimit.RateLimiter;

/** The {@code app.review-account} settings at startup; what the account can do is in {@code ReviewAccountTests}. */
class ReviewAccountCodesTests {

	@EnableConfigurationProperties(ReviewAccount.class)
	static class Config {
	}

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
		.withUserConfiguration(Config.class, ReviewAccountCodes.class)
		.withBean(StaffRepository.class, () -> mock(StaffRepository.class))
		.withBean(MembershipService.class, () -> mock(MembershipService.class))
		.withBean(RateLimiter.class, () -> mock(RateLimiter.class));

	@Test
	void offUnlessBothAreSet() {
		String email = "review@example.com";
		assertThat(new ReviewAccount(" Review@Example.com ", "482915").is(email)).isTrue();
		assertThat(new ReviewAccount(email, "482915").is("other@example.com")).isFalse();
		assertThat(new ReviewAccount(email, "").is(email)).isFalse();
		assertThat(new ReviewAccount(email, null).is(email)).isFalse();
		assertThat(new ReviewAccount("", "482915").is("")).isFalse();
		assertThat(new ReviewAccount(null, null).is(email)).isFalse();
		this.runner.run(context -> assertThat(context).hasNotFailed());
		this.runner.withPropertyValues("app.review-account.email=" + email, "app.review-account.code=012345")
			.run(context -> assertThat(context).hasNotFailed());
	}

	@Test
	void aWrongSettingFailsStartupWithoutShowingTheCode() {
		for (String code : new String[] { "48291", "4829157", "48291x" }) {
			this.runner.withPropertyValues("app.review-account.code=" + code)
				.run(context -> assertThat(context).getFailure().hasStackTraceContaining("APP_REVIEW_ACCOUNT_CODE")
					.satisfies(failure -> assertThat(org.assertj.core.util.Throwables.getStackTrace(failure)).doesNotContain(code)));
		}
		this.runner.withPropertyValues("app.review-account.email=not-an-email")
			.run(context -> assertThat(context).getFailure().hasStackTraceContaining("APP_REVIEW_ACCOUNT_EMAIL"));
		assertThat(new ReviewAccount("review@example.com", "482915").toString()).doesNotContain("482915");
	}

}
