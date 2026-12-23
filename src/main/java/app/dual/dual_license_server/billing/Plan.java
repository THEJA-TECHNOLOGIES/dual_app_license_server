package app.dual.dual_license_server.billing;

import java.time.Instant;

import lombok.Builder;
import lombok.With;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import app.dual.dual_license_server.common.PlanProperties;
import app.dual.dual_license_server.user.User;

/**
 * A plan (collection {@code plans}, {@code _id} = plan code), seeded once from {@code app.plans}
 * and edited in Theja Admin. {@code paid} is false for {@code free} and {@code business-free};
 * {@code revenuecatEntitlement} is set for Personal paid plans (store purchases, part 2).
 */
@With
@Builder
@Document("plans")
public record Plan(@Id String code, User.Edition edition, String name, PlanProperties.Plan limits, boolean paid,
		Integer tier, String revenuecatEntitlement, boolean active, Instant updatedAt, String updatedBy) {

	public Plan {
		if (tier == null) {
			tier = !paid ? 0 : (code != null && code.endsWith("pro") ? 2 : 1);
		}
	}

	/**
	 * Builds the canonical lowercase plan code: {@code <edition>_<normalized_name>}
	 * (e.g. {@code personal_plus}, {@code business_premium}).
	 */
	public static String codeFor(User.Edition edition, String name) {
		String normalized = name.trim().toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", "_")
			.replaceAll("^_+|_+$", "");
		return edition.name().toLowerCase(java.util.Locale.ROOT) + "_" + normalized;
	}

	/** A plan built from its {@code app.plans} entry (for test profiles). */
	static Plan seed(String code, PlanProperties.Plan limits, Instant now) {
		User.Edition edition = code.startsWith("business") ? User.Edition.BUSINESS : User.Edition.PERSONAL;
		boolean paid = !code.equals("free") && !code.equals("business-free") && !code.endsWith("_free");
		int tier = !paid ? 0 : (code.endsWith("pro") ? 2 : 1);
		return new Plan(code, edition, displayName(code), limits, paid, Integer.valueOf(tier),
				(paid && edition == User.Edition.PERSONAL) ? code : null, true, now, "seed");
	}

	/** "business-plus" → "Business Plus". */
	public static String displayName(String code) {
		StringBuilder name = new StringBuilder();
		for (String part : code.split("[-_]")) {
			if (!part.isEmpty()) {
				name.append(name.isEmpty() ? "" : " ").append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
			}
		}
		return name.toString();
	}

}
