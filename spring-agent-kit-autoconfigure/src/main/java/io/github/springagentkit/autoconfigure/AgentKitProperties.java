package io.github.springagentkit.autoconfigure;

import java.util.List;

import io.github.springagentkit.core.AgentDefinition;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration properties for Spring Agent Kit, bound from {@code spring-agent-kit.*}.
 */
@ConfigurationProperties(prefix = "spring-agent-kit")
public class AgentKitProperties {

	/**
	 * Whether Spring Agent Kit is enabled.
	 */
	private boolean enabled = true;

	/**
	 * System prompt applied to the default Spring AI backed agent.
	 */
	private String systemPrompt = "You are a helpful AI assistant. Answer clearly and concisely.";

	private List<AgentDefinition> agents = List.of();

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

}
