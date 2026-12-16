package app.dual.dual_license_server.user;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A signed-in person. Created on first successful sign-in; there is no separate sign-up.
 *
 * @param email lower-case; may be null for an Apple user who hid their email
 * @param planCode {@code free}, {@code plus} or {@code pro}
 */
@Document("users")
public record User(@Id String id, String email, Status status, String planCode, Instant createdAt, Instant lastSignInAt) {

	public static final String DEFAULT_PLAN = "free";

	public enum Status {
		ACTIVE, DISABLED
	}

	public boolean isActive() {
		return this.status == Status.ACTIVE;
	}

	public User withLastSignInAt(Instant at) {
		return new User(this.id, this.email, this.status, this.planCode, this.createdAt, at);
	}

	public User withEmail(String newEmail) {
		return new User(this.id, newEmail, this.status, this.planCode, this.createdAt, this.lastSignInAt);
	}

}
