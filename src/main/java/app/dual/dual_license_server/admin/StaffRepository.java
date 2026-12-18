package app.dual.dual_license_server.admin;

import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public interface StaffRepository extends ReactiveMongoRepository<Staff, String> {

	Mono<Staff> findByEmail(String email);

	Mono<Boolean> existsByRole(StaffRole role);

	Mono<Long> countByRoleAndStatus(StaffRole role, Staff.Status status);

	Flux<Staff> findAllByOrderByCreatedAtAsc();

}
