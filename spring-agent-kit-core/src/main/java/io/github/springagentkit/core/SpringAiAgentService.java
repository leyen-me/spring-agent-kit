package io.github.springagentkit.core;

import org.springframework.ai.chat.client.ChatClient;

import reactor.core.publisher.Flux;

/**
 * Default {@link AgentService} backed by a Spring AI {@link ChatClient}.
 */
public class SpringAiAgentService implements AgentService {

	private final ChatClient chatClient;

	public SpringAiAgentService(ChatClient chatClient) {
		this.chatClient = chatClient;
	}

	@Override
	public Flux<String> stream(String message) {
		return this.chatClient.prompt().user(message).stream().content();
	}

}
