package app.dual.dual_license_server.linkedaccount;

import java.time.Instant;

import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public interface LinkedAccountRepository extends ReactiveMongoRepository<LinkedAccount, String> {

	Flux<LinkedAccount> findByUserIdAndDeletedAtIsNull(String userId, Sort sort);

	Flux<LinkedAccount> findByUserIdAndUpdatedAtGreaterThanEqual(String userId, Instant since, Sort sort);

	Mono<Long> countByUserIdAndDeletedAtIsNull(String userId);

	Mono<Long> deleteByUserId(String userId);

}
