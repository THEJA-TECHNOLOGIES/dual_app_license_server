package app.dual.dual_license_server.license;

import org.springframework.data.mongodb.repository.ReactiveMongoRepository;

public interface LicenseRepository extends ReactiveMongoRepository<License, String> {

}
