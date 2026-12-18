package app.dual.dual_license_server.admin;

import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import reactor.core.publisher.Mono;

public interface StaffSessionRepository extends ReactiveMongoRepository<StaffSession, String> {

	Mono<StaffSession> findByRefreshTokenHash(String refreshTokenHash);

}
