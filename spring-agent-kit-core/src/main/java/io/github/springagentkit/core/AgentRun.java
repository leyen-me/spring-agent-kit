package io.github.springagentkit.core;

import java.util.List;

public record AgentRun(String agentId, String model, String userId, String sessionId, List<AgentMessage> history,
		String message, List<AgentAttachment> attachments) {

	public AgentRun {
		history = List.copyOf(history);
		attachments = List.copyOf(attachments);
	}

}
