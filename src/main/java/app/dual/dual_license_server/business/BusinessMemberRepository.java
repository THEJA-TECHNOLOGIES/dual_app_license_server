package app.dual.dual_license_server.business;

import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public interface BusinessMemberRepository extends ReactiveMongoRepository<BusinessMember, String> {

	Mono<BusinessMember> findByUserId(String userId);

	Mono<BusinessMember> findByBusinessIdAndUserId(String businessId, String userId);

	Flux<BusinessMember> findByBusinessId(String businessId);

	Mono<Long> countByBusinessIdAndUsesSeatTrue(String businessId);

}
