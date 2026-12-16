package app.dual.dual_license_server.device;

import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public interface DeviceRepository extends ReactiveMongoRepository<Device, String> {

	Mono<Device> findByUserIdAndInstallId(String userId, String installId);

	Mono<Device> findByIdAndUserId(String id, String userId);

	/** Active devices: those not revoked. */
	Flux<Device> findByUserIdAndRevokedAtIsNullOrderByCreatedAtAsc(String userId);

}
