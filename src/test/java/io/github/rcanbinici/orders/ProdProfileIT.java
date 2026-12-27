package io.github.rcanbinici.orders;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("prod")
@Import(TestcontainersConfiguration.class)
class ProdProfileIT {

	private final MockMvcTester mvc;

	@Autowired
	ProdProfileIT(MockMvcTester mvc) {
		this.mvc = mvc;
	}

	/** 404 and not 401: the filter chain lets these paths through, but nothing answers them. */
	@ParameterizedTest
	@ValueSource(strings = { "/v3/api-docs", "/v3/api-docs/swagger-config", "/swagger-ui.html", "/swagger-ui/index.html" })
	void theApiDocsDoNotExist(String path) {
		assertThat(mvc.get().uri(path)).hasStatus(HttpStatus.NOT_FOUND)
			.hasContentType(MediaType.APPLICATION_PROBLEM_JSON)
			.bodyJson()
			.extractingPath("$.type")
			.isEqualTo("urn:olist-order-service:problem:not-found");
	}

	@Test
	void theProbesStillAnswer() {
		assertThat(mvc.get().uri("/readyz")).hasStatusOk();
	}

}
