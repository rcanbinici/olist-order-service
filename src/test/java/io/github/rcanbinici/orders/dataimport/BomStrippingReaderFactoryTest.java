package io.github.rcanbinici.orders.dataimport;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ByteArrayResource;

class BomStrippingReaderFactoryTest {

	@ParameterizedTest
	@ValueSource(strings = { "\uFEFFname,name_en", "name,name_en" })
	void returnsTheFirstLineWithoutAByteOrderMark(String content) throws IOException {
		ByteArrayResource resource = new ByteArrayResource(content.getBytes(StandardCharsets.UTF_8));

		try (BufferedReader reader = new BomStrippingReaderFactory().create(resource, "UTF-8")) {
			assertThat(reader.readLine()).isEqualTo("name,name_en");
		}
	}

}
