package app.dual.dual_license_server.admin;

import java.time.Instant;

import lombok.Builder;
import lombok.With;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A Theja employee with access to Theja Admin; never a {@code users} document. {@code email} is
 * lower-case and unique; {@code totpSecretEnc} is the TOTP secret encrypted with {@code DataCipher};
 * {@code totpLastStep} is the last accepted TOTP time step (replay guard for sign-in and step-up).
 * {@code totpEnrolledAt} is when the authenticator was added (null without one, or if added before this was kept).
 * Kept after removal (disabled) for the audit.
 */
@With
@Builder
@Document("staff")
public record Staff(@Id String id, @Indexed(name = "email_unique", unique = true) String email, String name, StaffRole role,
		Status status, String totpSecretEnc, long totpLastStep, String invitedBy, Instant createdAt, Instant lastActiveAt,
		Instant totpEnrolledAt) {

	public enum Status {
		INVITED, ACTIVE, DISABLED
	}

}
