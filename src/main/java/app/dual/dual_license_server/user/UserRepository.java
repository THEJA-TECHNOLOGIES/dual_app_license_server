package app.dual.dual_license_server.user;

import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import reactor.core.publisher.Mono;

public interface UserRepository extends ReactiveMongoRepository<User, String> {

	/** {@code email} must already be lower-case. */
	Mono<User> findByEmail(String email);

}
