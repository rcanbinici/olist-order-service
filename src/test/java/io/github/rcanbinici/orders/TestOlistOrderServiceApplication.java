package io.github.rcanbinici.orders;

import org.springframework.boot.SpringApplication;

public class TestOlistOrderServiceApplication {

	public static void main(String[] args) {
		SpringApplication.from(OlistOrderServiceApplication::main).with(TestcontainersConfiguration.class).run(args);
	}

}
