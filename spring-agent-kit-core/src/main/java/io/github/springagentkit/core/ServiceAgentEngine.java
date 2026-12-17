package io.github.springagentkit.core;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;

public final class ServiceAgentEngine implements AgentEngine {

	private final AgentService service;

	public ServiceAgentEngine(AgentService service) {
		this.service = service;
	}

	@Override
	public List<AgentInfo> agents() {
		return List.of(new AgentInfo("default", "Assistant", List.of()));
	}

	@Override
	public void run(AgentRun request, AgentChannel channel) {
		if (!request.attachments().isEmpty()) {
			throw new IllegalArgumentException("This AgentService does not support attachments");
		}
		StringBuilder answer = new StringBuilder();
		try (var stream = this.service.stream(request.message()).toStream(1)) {
			stream.forEachOrdered(text -> {
				if (channel.cancelled()) {
					throw new CancellationException();
				}
				channel.emit("delta", Map.of("text", text));
				answer.append(text);
			});
		}
		channel.emit("final", Map.of("text", answer.toString()));
	}

}
