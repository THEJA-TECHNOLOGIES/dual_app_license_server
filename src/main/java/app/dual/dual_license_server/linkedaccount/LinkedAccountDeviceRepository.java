package app.dual.dual_license_server.linkedaccount;

import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import reactor.core.publisher.Mono;

public interface LinkedAccountDeviceRepository extends ReactiveMongoRepository<LinkedAccountDevice, String> {

	Mono<Long> countByLinkedAccountId(String linkedAccountId);

	Mono<Long> deleteByDeviceId(String deviceId);

	Mono<Long> deleteByLinkedAccountId(String linkedAccountId);

	Mono<Long> deleteByLinkedAccountIdAndDeviceId(String linkedAccountId, String deviceId);

}
