package app.dual.dual_license_server.user;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * One way a user signs in. {@code subject} is the provider's stable user id: the Google or
 * Apple {@code sub}, or the lower-case email for {@link Provider#EMAIL}.
 */
@Document("identities")
@CompoundIndex(name = "provider_subject_unique", def = "{ 'provider': 1, 'subject': 1 }", unique = true)
public record Identity(@Id String id, @Indexed(name = "userId") String userId, Provider provider, String subject,
		Instant createdAt) {

	public enum Provider {
		EMAIL, GOOGLE, APPLE
	}

}
