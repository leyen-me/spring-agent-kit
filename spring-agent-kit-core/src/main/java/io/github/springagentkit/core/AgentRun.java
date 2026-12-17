package io.github.springagentkit.core;

import java.util.List;

public record AgentRun(String agentId, String model, String userId, String sessionId, List<AgentMessage> history,
		String message, List<AgentAttachment> attachments, String reasoningLevel, String skill) {

	public AgentRun {
		history = List.copyOf(history);
		attachments = List.copyOf(attachments);
		reasoningLevel = reasoningLevel == null || reasoningLevel.isBlank() ? ModelInfo.REASONING_NONE : reasoningLevel;
		skill = skill == null ? "" : skill.strip();
	}

	public AgentRun(String agentId, String model, String userId, String sessionId, List<AgentMessage> history,
			String message, List<AgentAttachment> attachments) {
		this(agentId, model, userId, sessionId, history, message, attachments, ModelInfo.REASONING_NONE, "");
	}

	public AgentRun(String agentId, String model, String userId, String sessionId, List<AgentMessage> history,
			String message, List<AgentAttachment> attachments, String reasoningLevel) {
		this(agentId, model, userId, sessionId, history, message, attachments, reasoningLevel, "");
	}

}
