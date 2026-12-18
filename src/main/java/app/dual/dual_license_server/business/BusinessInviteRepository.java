package app.dual.dual_license_server.business;

import java.time.Instant;

import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public interface BusinessInviteRepository extends ReactiveMongoRepository<BusinessInvite, String> {

	Mono<BusinessInvite> findByTokenHash(String tokenHash);

	Mono<BusinessInvite> findByBusinessIdAndEmailHash(String businessId, String emailHash);

	Flux<BusinessInvite> findByEmailHashAndUsedAtIsNullAndExpiresAtAfterOrderByCreatedAtDesc(String emailHash, Instant now);

	Flux<BusinessInvite> findByBusinessIdAndUsedAtIsNullAndExpiresAtAfterOrderByCreatedAtAsc(String businessId, Instant now);

}
