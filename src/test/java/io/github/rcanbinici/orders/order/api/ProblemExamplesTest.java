package io.github.rcanbinici.orders.order.api;

import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** The examples themselves are tested in ApiDocsIT. */
class ProblemExamplesTest {

	private final ProblemExamples examples = new ProblemExamples(new ApiExceptionHandler(), JsonMapper.shared());

	@Test
	void anOperationWithoutExamplesIsNamed() {
		assertThatIllegalStateException().isThrownBy(() -> customise("other", new ApiResponses()))
			.withMessageContainingAll("'other'", "add a case", "ProblemExamples");
	}

	@Test
	void anUndocumentedStatusIsNamed() {
		assertMissing(new ApiResponses());
	}

	@Test
	void aStatusWithoutProblemJsonIsNamed() {
		assertMissing(new ApiResponses().addApiResponse("400", new ApiResponse()));
		assertMissing(new ApiResponses().addApiResponse("400",
				new ApiResponse().content(new Content().addMediaType("text/plain", new MediaType()))));
	}

	/** 400 is the status of the first example of "get". */
	private void assertMissing(ApiResponses responses) {
		assertThatIllegalStateException().isThrownBy(() -> customise("get", responses))
			.withMessageContainingAll("'get'", "status 400", "application/problem+json");
	}

	private void customise(String operationId, ApiResponses responses) {
		examples.customise(new OpenAPI().path("/path",
				new PathItem().get(new Operation().operationId(operationId).responses(responses))));
	}

}
