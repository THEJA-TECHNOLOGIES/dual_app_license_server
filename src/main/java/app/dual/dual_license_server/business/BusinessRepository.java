package app.dual.dual_license_server.business;

import org.springframework.data.mongodb.repository.ReactiveMongoRepository;

public interface BusinessRepository extends ReactiveMongoRepository<Business, String> {

}
