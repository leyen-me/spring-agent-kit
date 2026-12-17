package io.github.springagentkit.ui;

import java.util.List;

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

	private String accentColor;

	private String logo = "";

	private String welcome = "";

	private List<String> suggestions = List.of();

	public String getLogo() {
		return logo;
	}

	public void setLogo(String logo) {
		this.logo = logo;
	}

	public String getWelcome() {
		return welcome;
	}

	public void setWelcome(String welcome) {
		this.welcome = welcome;
	}

	public List<String> getSuggestions() {
		return suggestions;
	}

	public void setSuggestions(List<String> suggestions) {
		this.suggestions = List.copyOf(suggestions);
	}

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
		if (path == null || path.length() > 256 || !path.matches("(/[a-zA-Z0-9_-]+)+")) {
			throw new IllegalArgumentException("spring-agent-kit.ui.path must be a path such as /agent or /api/assistant");
		}
		this.path = path;
	}

	public String getTitle() {
		return this.title;
	}

	public void setTitle(String title) {
		this.title = title;
	}

	public String getAccentColor() {
		return this.accentColor;
	}

	public void setAccentColor(String accentColor) {
		if (accentColor == null || accentColor.isBlank()) {
			this.accentColor = null;
			return;
		}
		try {
			this.accentColor = ThemePalette.normalizeHex(accentColor);
		}
		catch (IllegalArgumentException ex) {
			throw new IllegalArgumentException(
					"spring-agent-kit.ui.accent-color must be a 3- or 6-digit hex color such as #2563eb or #fff", ex);
		}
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
