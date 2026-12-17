package io.github.springagentkit.autoconfigure;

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
