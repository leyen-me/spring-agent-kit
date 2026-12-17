package io.github.springagentkit.ui;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("spring-agent-kit.storage")
public record AgentStorageProperties(@DefaultValue("jdbc:sqlite:./spring-agent-kit.db") String url,
		String username, String password) {

	public AgentStorageProperties {
		if (url == null || !url.matches("jdbc:(sqlite|mysql|postgresql):.+")) {
			throw new IllegalArgumentException("spring-agent-kit.storage.url requires SQLite, MySQL or PostgreSQL");
		}
	}

	@Override
	public String toString() {
		return "AgentStorageProperties[redacted]";
	}

}
