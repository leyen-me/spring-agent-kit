package io.github.springagentkit.core;

import reactor.core.publisher.Flux;

/**
 * Fallback used when no model is configured, so the application still starts
 * and the UI can surface an actionable error instead of failing at startup.
 */
public class UnavailableAgentService implements AgentService {

	private final String reason;

	public UnavailableAgentService(String reason) {
		this.reason = reason;
	}

	@Override
	public Flux<String> stream(String message) {
		return Flux.error(new IllegalStateException(this.reason));
	}

	public String getReason() {
		return this.reason;
	}

}
