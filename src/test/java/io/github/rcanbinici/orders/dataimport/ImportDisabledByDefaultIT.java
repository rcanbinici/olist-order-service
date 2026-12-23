package io.github.rcanbinici.orders.dataimport;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rcanbinici.orders.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.job.Job;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.batch.autoconfigure.JobLauncherApplicationRunner;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class ImportDisabledByDefaultIT {

	private final ApplicationContext context;

	@Autowired
	ImportDisabledByDefaultIT(ApplicationContext context) {
		this.context = context;
	}

	@Test
	void defaultProfileHasNoJobAndNoJobRunner() {
		assertThat(context.getBeanNamesForType(Job.class)).isEmpty();
		assertThat(context.getBeanNamesForType(JobLauncherApplicationRunner.class)).isEmpty();
	}

}
