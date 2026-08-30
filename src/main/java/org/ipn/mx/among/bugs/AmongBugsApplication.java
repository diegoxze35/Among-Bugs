package org.ipn.mx.among.bugs;

import org.ipn.mx.among.bugs.config.DotEnvLoader;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class AmongBugsApplication {

	public static void main(String[] args) {
		DotEnvLoader.load();
		SpringApplication.run(AmongBugsApplication.class, args);
	}

}