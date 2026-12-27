package io.github.rcanbinici.orders;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class ApiDocsIT {

	private final MockMvcTester mvc;

	private MvcTestResult docs;

	@Autowired
	ApiDocsIT(MockMvcTester mvc) {
		this.mvc = mvc;
	}

	@BeforeEach
	void readDocs() {
		docs = mvc.get().uri("/v3/api-docs").exchange();
	}

	@Test
	void describesTheThreePaths() {
		assertThat(docs).hasStatusOk();
		assertThat(docs).bodyJson()
			.extractingPath("$.paths")
			.asInstanceOf(InstanceOfAssertFactories.MAP)
			.containsOnlyKeys("/api/orders", "/api/orders/{id}", "/api/orders/{id}/status-changes");
	}

	@Test
	void documentsEveryResponse() {
		assertResponses("['/api/orders'].post", "201", "400", "401", "403", "422");
		assertResponses("['/api/orders'].get", "200", "400", "401", "403");
		assertResponses("['/api/orders/{id}'].get", "200", "400", "401", "403", "404");
		assertResponses("['/api/orders/{id}/status-changes'].post", "200", "400", "401", "403", "404", "409");
		assertThat(docs).bodyJson()
			.extractingPath("$.paths['/api/orders'].post.responses['422'].content['application/problem+json'].schema.$ref")
			.isEqualTo("#/components/schemas/ProblemDetail");
	}

	@Test
	void everyDocumentedErrorHasExamples() {
		assertExamples("['/api/orders'].post", "400", "validation-failed", "malformed-request");
		assertExamples("['/api/orders'].post", "401", "unauthorized");
		assertExamples("['/api/orders'].post", "403", "forbidden");
		assertExamples("['/api/orders'].post", "422", "unknown-reference", "payment-total-mismatch",
				"delivery-address-required", "idempotency-key-reused");
		assertExamples("['/api/orders'].get", "400", "validation-failed", "invalid-parameter");
		assertExamples("['/api/orders'].get", "401", "unauthorized");
		assertExamples("['/api/orders'].get", "403", "forbidden");
		assertExamples("['/api/orders/{id}'].get", "400", "validation-failed");
		assertExamples("['/api/orders/{id}'].get", "401", "unauthorized");
		assertExamples("['/api/orders/{id}'].get", "403", "forbidden");
		assertExamples("['/api/orders/{id}'].get", "404", "order-not-found");
		assertExamples("['/api/orders/{id}/status-changes'].post", "400", "validation-failed", "malformed-request");
		assertExamples("['/api/orders/{id}/status-changes'].post", "401", "unauthorized");
		assertExamples("['/api/orders/{id}/status-changes'].post", "403", "status-change-not-permitted", "forbidden");
		assertExamples("['/api/orders/{id}/status-changes'].post", "404", "order-not-found");
		assertExamples("['/api/orders/{id}/status-changes'].post", "409", "illegal-status-transition",
				"concurrent-modification");
	}

	/** Whole examples, to see that they look like the real answers: with their extra fields and nothing else. */
	@Test
	void examplesLookLikeTheRealErrors() {
		assertThat(docs).bodyJson()
			.extractingPath(
					"$.paths['/api/orders/{id}/status-changes'].post.responses['409'].content['application/problem+json']"
							+ ".examples['illegal-status-transition'].value")
			.isEqualTo(Map.of("type", "urn:olist-order-service:problem:illegal-status-transition", "title",
					"Illegal status transition", "status", 409, "detail",
					"An order in status 'approved' cannot change to 'shipped'", "currentStatus", "approved",
					"requestedStatus", "shipped", "allowedStatuses", List.of("invoiced", "canceled", "unavailable")));
		assertThat(docs).bodyJson()
			.extractingPath("$.paths['/api/orders'].post.responses['400'].content['application/problem+json']"
					+ ".examples['validation-failed'].value.errors")
			.isEqualTo(List.of(
					Map.of("field", "lines[0].productId", "message", "must be 32 lowercase hexadecimal characters")));
		assertThat(docs).bodyJson()
			.extractingPath("$.paths['/api/orders'].get.responses['401'].content['application/problem+json']"
					+ ".examples['unauthorized'].value")
			.isEqualTo(Map.of("type", "urn:olist-order-service:problem:unauthorized", "title", "Unauthorized", "status",
					401, "detail", "The request needs a valid bearer token."));
	}

	@Test
	void everyOperationNeedsATokenFromKeycloak() {
		assertThat(docs).bodyJson().extractingPath("$.components.securitySchemes.keycloak").asInstanceOf(
				InstanceOfAssertFactories.MAP).containsEntry("type", "oauth2");
		assertThat(docs).bodyJson()
			.extractingPath("$.components.securitySchemes.keycloak.flows.authorizationCode.authorizationUrl")
			.isEqualTo("http://localhost:8180/realms/olist/protocol/openid-connect/auth");
		assertThat(docs).bodyJson()
			.extractingPath("$.components.securitySchemes.keycloak.flows.authorizationCode.tokenUrl")
			.isEqualTo("http://localhost:8180/realms/olist/protocol/openid-connect/token");
		for (String operation : List.of("['/api/orders'].post", "['/api/orders'].get", "['/api/orders/{id}'].get",
				"['/api/orders/{id}/status-changes'].post")) {
			assertThat(docs).bodyJson()
				.extractingPath("$.paths" + operation + ".security")
				.isEqualTo(List.of(Map.of("keycloak", List.of())));
		}
	}

	@Test
	void describesTheIdempotencyKey() {
		assertThat(docs).bodyJson()
			.extractingPath("$.paths['/api/orders'].post.parameters[*].name")
			.isEqualTo(List.of("Idempotency-Key"));
		assertThat(docs).bodyJson()
			.extractingPath("$.paths['/api/orders'].post.parameters[0]")
			.asInstanceOf(InstanceOfAssertFactories.MAP)
			.containsEntry("in", "header")
			.containsEntry("required", false)
			.extractingByKey("description", InstanceOfAssertFactories.STRING)
			.contains("24 hours", "not a quoted string", "409");
		assertThat(docs).bodyJson()
			.extractingPath("$.paths['/api/orders'].post.parameters[0].schema.pattern")
			.isEqualTo("^[!-~]{1,255}$");
		assertThat(docs).bodyJson()
			.extractingPath("$.paths['/api/orders'].post.responses['201'].headers['Idempotent-Replayed'].schema.type")
			.isEqualTo("boolean");
		assertThat(docs).bodyJson()
			.extractingPath("$.paths['/api/orders'].post.responses['422'].description")
			.asString()
			.contains("Idempotency-Key");
	}

	/** The token is a parameter of the controller methods, but not of the API. */
	@Test
	void theCallerIsNotAParameter() {
		assertThat(docs).bodyJson()
			.extractingPath("$.paths['/api/orders'].get.parameters[*].name")
			.isEqualTo(List.of("status", "customerId", "purchasedFrom", "purchasedTo", "page", "size", "sort"));
		assertThat(docs).bodyJson()
			.extractingPath("$.paths['/api/orders/{id}'].get.parameters[*].name")
			.isEqualTo(List.of("id"));
	}

	@Test
	void swaggerUiLogsInWithPkce() {
		assertThat(mvc.get().uri("/swagger-ui/swagger-initializer.js")).hasStatusOk()
			.bodyText()
			.contains("\"clientId\":\"olist-order-service-swagger\"")
			.contains("\"usePkceWithAuthorizationCodeGrant\":true");
	}

	@Test
	void listsTheEnumValuesAsTheyAppearInJson() {
		List<String> statuses = List.of("created", "approved", "invoiced", "processing", "shipped", "delivered",
				"canceled", "unavailable");
		assertEnum("$.paths['/api/orders'].get.parameters[?(@.name=='status')].schema.enum[*]", statuses);
		assertEnum("$.components.schemas.StatusChangeRequest.properties.status.enum[*]", statuses);
		assertEnum("$.components.schemas.OrderDetail.properties.status.enum[*]", statuses);
		assertEnum("$.components.schemas.OrderPayment.properties.type.enum[*]",
				List.of("credit_card", "boleto", "voucher", "debit_card", "not_defined"));
		// New payments cannot be "not_defined"; see DefinedPaymentType.
		assertEnum("$.components.schemas.PaymentRequest.properties.type.enum[*]",
				List.of("credit_card", "boleto", "voucher", "debit_card"));
	}

	@Test
	void servesSwaggerUi() {
		assertThat(mvc.get().uri("/swagger-ui.html")).hasStatus3xxRedirection()
			.hasRedirectedUrl("/swagger-ui/index.html");
		assertThat(mvc.get().uri("/swagger-ui/index.html")).hasStatusOk();
	}

	private void assertResponses(String operation, String... statusCodes) {
		assertThat(docs).bodyJson()
			.extractingPath("$.paths" + operation + ".responses")
			.asInstanceOf(InstanceOfAssertFactories.MAP)
			.containsOnlyKeys((Object[]) statusCodes);
	}

	private void assertExamples(String operation, String statusCode, String... names) {
		String examples = "$.paths" + operation + ".responses['" + statusCode
				+ "'].content['application/problem+json'].examples";
		assertThat(docs).bodyJson()
			.extractingPath(examples)
			.asInstanceOf(InstanceOfAssertFactories.MAP)
			.containsOnlyKeys((Object[]) names);
		for (String name : names) {
			assertThat(docs).bodyJson()
				.extractingPath(examples + "['" + name + "'].value")
				.asInstanceOf(InstanceOfAssertFactories.MAP)
				.containsEntry("type", "urn:olist-order-service:problem:" + name)
				.containsEntry("status", Integer.valueOf(statusCode))
				.containsKeys("title", "detail");
		}
	}

	private void assertEnum(String path, List<String> values) {
		assertThat(docs).bodyJson().extractingPath(path).isEqualTo(values);
	}

}
