package app.dual.dual_license_server;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.mongodb.MongoDBContainer;
import org.testcontainers.utility.DockerImageName;

@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

	@Bean
	@ServiceConnection
	MongoDBContainer mongoDbContainer() {
		// Replica set: sign-in uses multi-document transactions, which standalone MongoDB refuses.
		return new MongoDBContainer(DockerImageName.parse("mongo:8.0")).withReplicaSet();
	}

}
