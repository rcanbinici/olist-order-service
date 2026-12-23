package io.github.rcanbinici.orders;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;

@SpringBootApplication
public class OlistOrderServiceApplication {

	public static void main(String[] args) {
		ConfigurableApplicationContext context = SpringApplication.run(OlistOrderServiceApplication.class, args);
		if (context.getEnvironment().matchesProfiles("import")) {
			// Without this, a failed import would still end with exit code 0.
			System.exit(SpringApplication.exit(context));
		}
	}

}
