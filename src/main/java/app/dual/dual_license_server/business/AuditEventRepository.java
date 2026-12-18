package app.dual.dual_license_server.business;

import org.springframework.data.mongodb.repository.ReactiveMongoRepository;

/** Insert-only use: the audit log is never updated or deleted. */
public interface AuditEventRepository extends ReactiveMongoRepository<AuditEvent, String> {

}
