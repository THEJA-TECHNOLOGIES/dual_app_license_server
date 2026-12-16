package app.dual.dual_license_server.auth;

import org.springframework.data.mongodb.repository.ReactiveMongoRepository;

public interface PendingSignInRepository extends ReactiveMongoRepository<PendingSignIn, String> {
}
