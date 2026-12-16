package app.dual.dual_license_server.user;

import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.user.Identity.Provider;

public interface IdentityRepository extends ReactiveMongoRepository<Identity, String> {

	Mono<Identity> findByProviderAndSubject(Provider provider, String subject);

	Mono<Boolean> existsByUserIdAndProvider(String userId, Provider provider);

}
