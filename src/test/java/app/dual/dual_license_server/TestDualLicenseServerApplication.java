package app.dual.dual_license_server;

import org.springframework.boot.SpringApplication;

public class TestDualLicenseServerApplication {

	public static void main(String[] args) {
		SpringApplication.from(DualLicenseServerApplication::main).with(TestcontainersConfiguration.class).run(args);
	}

}
