package io.github.springagentkit.autoconfigure;

import java.util.ArrayList;
import java.util.List;

import io.github.springagentkit.core.ModelInfo;
import org.junit.jupiter.api.Test;

import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ModelMetadataTests {

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
			.withConfiguration(AutoConfigurations.of(AgentKitAutoConfiguration.class));

	@Test
	void metadataDefaultsWhenUnconfigured() {
		this.runner.run(context -> {
			assertThat(context).hasNotFailed();
			assertThat(context.getBean(AgentKitProperties.class).modelMetadata()).isEmpty();
		});
	}

	@Test
	void bindsModelMetadataWithFieldDefaults() {
		this.runner.withPropertyValues("spring-agent-kit.models.test.context-length=128000",
				"spring-agent-kit.models.test.output-length=16000", "spring-agent-kit.models.test.vision=true")
				.run(context -> {
					assertThat(context).hasNotFailed();
					ModelInfo info = context.getBean(AgentKitProperties.class).modelMetadata().get("test");
					assertThat(info).isEqualTo(new ModelInfo("test", List.of("none"), 128000, 16000, true));
				});
	}

	@Test
	void bindsCustomReasoningLevelsInOrder() {
		this.runner.withPropertyValues("spring-agent-kit.models.test.reasoning-levels[0]=none",
				"spring-agent-kit.models.test.reasoning-levels[1]=low",
				"spring-agent-kit.models.test.reasoning-levels[2]=xhigh").run(context -> {
					assertThat(context).hasNotFailed();
					ModelInfo info = context.getBean(AgentKitProperties.class).modelMetadata().get("test");
					assertThat(info.reasoningLevels()).containsExactly("none", "low", "xhigh");
				});
	}

	@Test
	void rejectsReasoningLevelsWithoutNone() {
		this.runner.withPropertyValues("spring-agent-kit.models.test.reasoning-levels[0]=high").run(context -> {
			assertThat(context).hasFailed();
			assertThat(context.getStartupFailure()).hasStackTraceContaining("must include 'none'");
		});
	}

	@Test
	void rejectsDuplicateAndUnknownReasoningLevels() {
		this.runner.withPropertyValues("spring-agent-kit.models.test.reasoning-levels[0]=none",
				"spring-agent-kit.models.test.reasoning-levels[1]=none").run(context -> {
					assertThat(context).hasFailed();
					assertThat(context.getStartupFailure()).hasStackTraceContaining("Duplicate reasoning level");
				});
		this.runner.withPropertyValues("spring-agent-kit.models.test.reasoning-levels[0]=none",
				"spring-agent-kit.models.test.reasoning-levels[1]=HIGH").run(context -> {
					assertThat(context).hasFailed();
					assertThat(context.getStartupFailure()).hasStackTraceContaining("Unsupported reasoning level");
				});
	}

	@Test
	void rejectsInvalidContextAndOutputLengths() {
		this.runner.withPropertyValues("spring-agent-kit.models.test.context-length=512").run(context -> {
			assertThat(context).hasFailed();
			assertThat(context.getStartupFailure()).hasStackTraceContaining("context-length must be between");
		});
		this.runner.withPropertyValues("spring-agent-kit.models.test.context-length=16000",
				"spring-agent-kit.models.test.output-length=20000").run(context -> {
					assertThat(context).hasFailed();
					assertThat(context.getStartupFailure()).hasStackTraceContaining("output-length must be between");
				});
	}

	@Test
	void modelInfoDefaultsAndDefensiveCopyAreImmutable() {
		ModelInfo defaults = ModelInfo.defaults("model");
		assertThat(defaults).isEqualTo(new ModelInfo("model", List.of("none"), 256000, 32000, false));
		List<String> levels = new ArrayList<>(List.of("none", "high"));
		ModelInfo info = new ModelInfo("model", levels, 64000, 2000, true);
		levels.add("low");
		assertThat(info.reasoningLevels()).containsExactly("none", "high");
		assertThatThrownBy(() -> info.reasoningLevels().add("low"))
				.isInstanceOf(UnsupportedOperationException.class);
		assertThatThrownBy(() -> new ModelInfo("model", List.of(), 64000, 2000, false))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new ModelInfo("model", List.of("none"), 64000, 0, false))
				.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void agentInfoThreeArgConstructorProvidesDefaultsAndMetadata() {
		var agent = new io.github.springagentkit.core.AgentInfo("a", "A", List.of("m1", "m2"));
		assertThat(agent.defaultModel()).isEqualTo("m1");
		assertThat(agent.modelMetadata()).containsOnlyKeys("m1", "m2");
		assertThat(agent.modelMetadata().get("m2")).isEqualTo(ModelInfo.defaults("m2"));
		var empty = new io.github.springagentkit.core.AgentInfo("a", "A", List.of());
		assertThat(empty.defaultModel()).isEmpty();
		assertThat(empty.modelMetadata()).isEmpty();
	}

}
