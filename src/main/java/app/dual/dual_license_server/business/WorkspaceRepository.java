package app.dual.dual_license_server.business;

import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public interface WorkspaceRepository extends ReactiveMongoRepository<Workspace, String> {

	Flux<Workspace> findByBusinessIdOrderByCreatedAtAsc(String businessId);

	Mono<Long> countByBusinessIdAndArchivedAtIsNull(String businessId);

}
