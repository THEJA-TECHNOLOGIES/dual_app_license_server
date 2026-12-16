package app.dual.dual_license_server.common.security;

import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import reactor.core.publisher.Mono;

public interface RefreshTokenRepository extends ReactiveMongoRepository<RefreshToken, String> {

	Mono<RefreshToken> findByTokenHash(String tokenHash);

}
