package io.github.springagentkit.core;

import java.util.List;

public record AgentRun(String agentId, String model, String userId, String sessionId, List<AgentMessage> history,
		String message, List<AgentAttachment> attachments, String reasoningLevel) {

	public AgentRun {
		history = List.copyOf(history);
		attachments = List.copyOf(attachments);
		reasoningLevel = reasoningLevel == null || reasoningLevel.isBlank() ? ModelInfo.REASONING_NONE : reasoningLevel;
	}

	public AgentRun(String agentId, String model, String userId, String sessionId, List<AgentMessage> history,
			String message, List<AgentAttachment> attachments) {
		this(agentId, model, userId, sessionId, history, message, attachments, ModelInfo.REASONING_NONE);
	}

}
