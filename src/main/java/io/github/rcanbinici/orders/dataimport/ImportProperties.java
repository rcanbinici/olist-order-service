package io.github.rcanbinici.orders.dataimport;

import java.nio.file.Path;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Settings of the Olist import.
 *
 * @param inputDir directory with the Olist CSV files
 * @param outputDir directory for the report and the rejected rows
 * @param chunkSize rows written per transaction
 * @param skipLimit invalid rows allowed per file before the job fails
 */
@Validated
@ConfigurationProperties("app.import")
public record ImportProperties(
		@NotNull @DefaultValue("data/olist") Path inputDir,
		@NotNull @DefaultValue("data") Path outputDir,
		@Min(1) @DefaultValue("1000") int chunkSize,
		@Min(1) @DefaultValue("100") int skipLimit) {
}
