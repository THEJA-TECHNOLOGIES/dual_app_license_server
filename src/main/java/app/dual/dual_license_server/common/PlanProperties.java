package app.dual.dual_license_server.common;

import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.data.annotation.PersistenceCreator;

/**
 * Per-plan limits ({@code app.plans.<code>.*}), keyed by plan code ({@code free},
 * {@code plus}, {@code pro}). {@value #UNLIMITED} means no limit. Only the seed of the
 * {@code plans} collection; limits are read through {@code billing.PlanCatalog}.
 */
@ConfigurationProperties("app")
public record PlanProperties(@DefaultValue Map<String, Plan> plans) {

	/** A {@code max-devices} or {@code max-linked-accounts} value meaning "no limit". */
	public static final int UNLIMITED = -1;

	/**
	 * Business plans also set {@code maxWorkspaces}, {@code maxLinkedAccountsPerWorkspace} and,
	 * for business-free, {@code includedSeats}; they are 0 (not used) for personal plans.
	 */
	public record Plan(int maxDevices, int maxLinkedAccounts, boolean desktop, boolean sync, boolean loginSync,
			boolean appLock, int maxWorkspaces, int maxLinkedAccountsPerWorkspace, int includedSeats) {

		@PersistenceCreator
		public Plan(int maxDevices, int maxLinkedAccounts, boolean desktop, boolean sync, boolean loginSync,
				Boolean appLock, int maxWorkspaces, int maxLinkedAccountsPerWorkspace, int includedSeats) {
			this(maxDevices, maxLinkedAccounts, desktop, sync, loginSync, Boolean.TRUE.equals(appLock),
					maxWorkspaces, maxLinkedAccountsPerWorkspace, includedSeats);
		}

		public Plan(int maxDevices, int maxLinkedAccounts, boolean desktop, boolean sync, boolean loginSync,
				int maxWorkspaces, int maxLinkedAccountsPerWorkspace, int includedSeats) {
			this(maxDevices, maxLinkedAccounts, desktop, sync, loginSync, false, maxWorkspaces,
					maxLinkedAccountsPerWorkspace, includedSeats);
		}

		public static final Plan DEFAULT_FREE = new Plan(1, 2, true, true, false, false, 0, 0, 0);

		public static final Plan DEFAULT_BUSINESS_FREE = new Plan(1, -1, true, true, false, false, 2, 5, 2);

	}

	/** Limits of a plan; an unknown plan code gets the {@code free} limits. */
	public Plan limits(String planCode) {
		Plan plan = this.plans.getOrDefault(planCode, this.plans.get("free"));
		if (plan == null) {
			throw new IllegalStateException("No limits configured for plan '" + planCode + "' or 'free'");
		}
		return plan;
	}

	/** Device limit for a plan, or {@value #UNLIMITED}; an unknown plan code gets the {@code free} limit. */
	public int maxDevices(String planCode) {
		return limits(planCode).maxDevices();
	}

	public boolean hasUnlimitedDevices(String planCode) {
		return maxDevices(planCode) < 0;
	}

}
