package app.dual.dual_license_server.user;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.Assert;

/**
 * How many days after its deletion an account's devices and DELETED user record are removed, and
 * (earlier) its name, email and phone from billing events and the audit log. The website promises
 * 30 days for the second, so the default leaves two more nights for a failed run.
 */
@ConfigurationProperties("app.retention")
public record RetentionProperties(@DefaultValue("365") int deletedAccountDays, @DefaultValue("28") int redactAfterDays) {

	public RetentionProperties {
		Assert.isTrue(deletedAccountDays > 0, "app.retention.deleted-account-days must be at least 1");
		Assert.isTrue(redactAfterDays > 0, "app.retention.redact-after-days must be at least 1");
	}

}
