package app.dual.dual_license_server.business;

import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public interface WorkspaceMemberRepository extends ReactiveMongoRepository<WorkspaceMember, String> {

	Flux<WorkspaceMember> findByUserId(String userId);

	Flux<WorkspaceMember> findByWorkspaceId(String workspaceId);

	Mono<WorkspaceMember> findByWorkspaceIdAndUserId(String workspaceId, String userId);

	Mono<Long> deleteByUserId(String userId);

}
