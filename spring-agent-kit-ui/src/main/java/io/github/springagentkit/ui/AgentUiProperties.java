package io.github.springagentkit.ui;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration properties for the built-in Agent UI, bound from
 * {@code spring-agent-kit.ui.*}.
 */
@ConfigurationProperties(prefix = "spring-agent-kit.ui")
public class AgentUiProperties {

	/**
	 * Whether the built-in UI and its HTTP endpoints are enabled.
	 */
	private boolean enabled = true;

	/**
	 * Path the UI is served on. Must start with "/" and must not end with "/".
	 */
	private String path = "/agent";

	/**
	 * Title shown in the UI header and browser tab.
	 */
	private String title = "Spring Agent Kit";

	public boolean isEnabled() {
		return this.enabled;
	}

	public void setEnabled(boolean enabled) {
		this.enabled = enabled;
	}

	public String getPath() {
		return this.path;
	}

	public void setPath(String path) {
		this.path = path;
	}

	public String getTitle() {
		return this.title;
	}

	public void setTitle(String title) {
		this.title = title;
	}

	/**
	 * Returns the configured path with a guaranteed leading slash and no trailing slash.
	 */
	public String getNormalizedPath() {
		String p = (this.path == null || this.path.isBlank()) ? "/agent" : this.path.trim();
		if (!p.startsWith("/")) {
			p = "/" + p;
		}
		while (p.length() > 1 && p.endsWith("/")) {
			p = p.substring(0, p.length() - 1);
		}
		return p;
	}

}
