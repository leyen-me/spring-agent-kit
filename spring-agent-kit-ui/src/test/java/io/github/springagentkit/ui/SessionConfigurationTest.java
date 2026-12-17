package io.github.springagentkit.ui;

import io.github.springagentkit.core.AgentService;
import io.github.springagentkit.core.ServiceAgentEngine;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class SessionConfigurationTest {

	private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
			.withConfiguration(AutoConfigurations.of(AgentUiAutoConfiguration.class))
			.withBean(AgentService.class, () -> Flux::just)
			.withBean(ServiceAgentEngine.class, () -> new ServiceAgentEngine(Flux::just))
			.withPropertyValues("spring-agent-kit.storage.url=jdbc:sqlite::memory:");

	@Test
	void disabledKitSkipsAllUiBeansEvenWithCustomService() {
		for (String key : new String[] { "spring-agent-kit.enabled", "spring-agent-kit.ui.enabled" }) {
			runner.withPropertyValues(key + "=false").run(context -> assertThat(context)
					.doesNotHaveBean(AgentUiController.class).doesNotHaveBean(SessionController.class)
					.doesNotHaveBean(SessionStore.class));
		}
	}

	@Test
	void invalidPathDoesNotStart() {
		runner.withPropertyValues("spring-agent-kit.ui.path=/api/**")
				.run(context -> assertThat(context).hasFailed());
	}

	@Test
	void invalidAccentColorDoesNotStart() {
		runner.withPropertyValues("spring-agent-kit.ui.accent-color=blue")
				.run(context -> assertThat(context).hasFailed());
	}

	@Test
	void emptyAccentColorUsesBuiltInDefaults() {
		runner.withPropertyValues("spring-agent-kit.ui.accent-color=").run(context -> {
			assertThat(context).hasNotFailed();
			assertThat(context.getBean(AgentUiProperties.class).getAccentColor()).isNull();
		});
	}

}
