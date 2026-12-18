package app.dual.dual_license_server.linkedaccount;

import java.time.Instant;
import java.util.Collection;

import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public interface LinkedAccountRepository extends ReactiveMongoRepository<LinkedAccount, String> {

	Flux<LinkedAccount> findByUserIdAndDeletedAtIsNull(String userId, Sort sort);

	Flux<LinkedAccount> findByUserIdAndUpdatedAtGreaterThanEqual(String userId, Instant since, Sort sort);

	Mono<Long> countByUserIdAndDeletedAtIsNull(String userId);

	Mono<Long> deleteByUserId(String userId);

	Mono<Long> countByWorkspaceIdAndDeletedAtIsNull(String workspaceId);

	Flux<LinkedAccount> findByWorkspaceIdInAndDeletedAtIsNull(Collection<String> workspaceIds, Sort sort);

	Flux<LinkedAccount> findByWorkspaceIdInAndUpdatedAtGreaterThanEqual(Collection<String> workspaceIds, Instant since, Sort sort);

	Flux<LinkedAccount> findByWorkspaceIdAndIdentifierHashAndDeletedAtIsNull(String workspaceId, String identifierHash);

}
