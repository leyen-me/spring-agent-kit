package io.github.springagentkit.core;

import reactor.core.publisher.Flux;

/**
 * Entry point for talking to an agent.
 *
 * <p>The default implementation delegates to Spring AI's {@code ChatClient}.
 * Provide your own {@code AgentService} bean to fully replace it.</p>
 */
public interface AgentService {

	/**
	 * Streams the agent's reply to a single user message, token by token.
	 * @param message the user message, never {@code null} or blank
	 * @return a cold {@link Flux} of content chunks
	 */
	Flux<String> stream(String message);

}
