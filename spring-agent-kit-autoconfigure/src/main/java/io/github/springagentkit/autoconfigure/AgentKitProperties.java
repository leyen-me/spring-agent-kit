package io.github.springagentkit.autoconfigure;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.github.springagentkit.core.AgentDefinition;
import io.github.springagentkit.core.ModelInfo;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration properties for Spring Agent Kit, bound from {@code spring-agent-kit.*}.
 */
@ConfigurationProperties(prefix = "spring-agent-kit")
public class AgentKitProperties implements InitializingBean {

	/**
	 * Whether Spring Agent Kit is enabled.
	 */
	private boolean enabled = true;

	/**
	 * System prompt applied to the default Spring AI backed agent.
	 */
	private String systemPrompt = "You are a helpful AI assistant. Answer clearly and concisely.";

	private List<AgentDefinition> agents = List.of();

	private Map<String, ModelProperties> models = new LinkedHashMap<>();

	private String skillsDirectory;

	private boolean sharedKnowledge;

	public boolean isSharedKnowledge() {
		return this.sharedKnowledge;
	}

	public void setSharedKnowledge(boolean sharedKnowledge) {
		this.sharedKnowledge = sharedKnowledge;
	}

	public List<AgentDefinition> getAgents() {
		return this.agents;
	}

	public void setAgents(List<AgentDefinition> agents) {
		this.agents = List.copyOf(agents);
	}

	public Map<String, ModelProperties> getModels() {
		return this.models;
	}

	public void setModels(Map<String, ModelProperties> models) {
		this.models = models == null ? new LinkedHashMap<>() : new LinkedHashMap<>(models);
	}

	/**
	 * Validates configured model metadata and converts it to immutable metadata.
	 * @return model metadata keyed by exact model name
	 */
	public Map<String, ModelInfo> modelMetadata() {
		Map<String, ModelInfo> metadata = new LinkedHashMap<>();
		for (Map.Entry<String, ModelProperties> entry : this.models.entrySet()) {
			String name = entry.getKey();
			if (name == null || name.isBlank()) {
				throw new IllegalArgumentException("spring-agent-kit.models contains a blank model name");
			}
			if (entry.getValue() == null) {
				throw new IllegalArgumentException("Invalid spring-agent-kit.models." + name + ": configuration is null");
			}
			try {
				metadata.put(name, entry.getValue().toModelInfo(name));
			}
			catch (IllegalArgumentException ex) {
				throw new IllegalArgumentException(
						"Invalid spring-agent-kit.models." + name + ": " + ex.getMessage(), ex);
			}
		}
		return Collections.unmodifiableMap(metadata);
	}

	@Override
	public void afterPropertiesSet() {
		modelMetadata();
	}

	public String getSkillsDirectory() {
		return this.skillsDirectory;
	}

	public void setSkillsDirectory(String skillsDirectory) {
		this.skillsDirectory = skillsDirectory;
	}

	public boolean isEnabled() {
		return this.enabled;
	}

	public void setEnabled(boolean enabled) {
		this.enabled = enabled;
	}

	public String getSystemPrompt() {
		return this.systemPrompt;
	}

	public void setSystemPrompt(String systemPrompt) {
		this.systemPrompt = systemPrompt;
	}

	public static class ModelProperties {

		private List<String> reasoningLevels = new ArrayList<>(List.of(ModelInfo.REASONING_NONE));

		private int contextLength = 256000;

		private int outputLength = 32000;

		private boolean vision;

		public List<String> getReasoningLevels() {
			return this.reasoningLevels;
		}

		public void setReasoningLevels(List<String> reasoningLevels) {
			this.reasoningLevels = reasoningLevels == null ? new ArrayList<>(List.of(ModelInfo.REASONING_NONE))
					: new ArrayList<>(reasoningLevels);
		}

		public int getContextLength() {
			return this.contextLength;
		}

		public void setContextLength(int contextLength) {
			this.contextLength = contextLength;
		}

		public int getOutputLength() {
			return this.outputLength;
		}

		public void setOutputLength(int outputLength) {
			this.outputLength = outputLength;
		}

		public boolean isVision() {
			return this.vision;
		}

		public void setVision(boolean vision) {
			this.vision = vision;
		}

		ModelInfo toModelInfo(String name) {
			return new ModelInfo(name, this.reasoningLevels, this.contextLength, this.outputLength, this.vision);
		}

	}

}
