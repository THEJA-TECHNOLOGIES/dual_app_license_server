package app.dual.dual_license_server.report;

import org.springframework.data.mongodb.repository.ReactiveMongoRepository;

public interface SiteFailureRepository extends ReactiveMongoRepository<SiteFailure, String> {

}
