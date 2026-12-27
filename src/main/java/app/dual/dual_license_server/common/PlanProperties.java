package app.dual.dual_license_server.common;

import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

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
	 * Business plans also set {@code maxWorkspaces}, {@code maxLinkedAccountsPerWorkspace} and
	 * {@code includedSeats} (a free plan's seats, a paid plan's minimum); they are 0 (not used) for
	 * personal plans.
	 */
	public record Plan(int maxDevices, int maxLinkedAccounts, boolean desktop, boolean sync, boolean loginSync,
			Boolean appLock, int maxWorkspaces, int maxLinkedAccountsPerWorkspace, int includedSeats) {

		@ConstructorBinding
		public Plan {
			if (appLock == null) {
				appLock = false;
			}
		}

		public Plan(int maxDevices, int maxLinkedAccounts, boolean desktop, boolean sync, boolean loginSync,
				int maxWorkspaces, int maxLinkedAccountsPerWorkspace, int includedSeats) {
			this(maxDevices, maxLinkedAccounts, desktop, sync, loginSync, Boolean.FALSE, maxWorkspaces,
					maxLinkedAccountsPerWorkspace, includedSeats);
		}

		/** Nothing allowed: used only while the database has no plan to apply, until an admin creates it. */
		public static final Plan NONE = new Plan(0, 0, false, false, false, false, 0, 0, 0);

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
