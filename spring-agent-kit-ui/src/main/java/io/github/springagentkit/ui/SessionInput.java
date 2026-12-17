package io.github.springagentkit.ui;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import io.github.springagentkit.core.AgentAttachment;
import io.github.springagentkit.core.AgentInfo;
import io.github.springagentkit.core.ModelInfo;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

record SessionInput(String message, String clientMessageId, String mode, String model, List<AgentAttachment> attachments,
		String reasoningLevel, String skill) {

	private static final Set<String> TYPES = Set.of("text/plain", "text/markdown", "text/csv", "application/json",
			"image/png", "image/jpeg", "image/webp");

	private static final int MAX_ATTACHMENTS = 4;

	private static final int MAX_ATTACHMENT_BYTES = 5 * 1024 * 1024;

	SessionInput {
		message = message == null ? "" : message.strip();
		clientMessageId = clientMessageId == null ? UUID.randomUUID().toString() : clientMessageId;
		mode = mode == null ? "queue" : mode;
		model = model == null ? "" : model;
		attachments = attachments == null ? List.of() : List.copyOf(attachments);
		reasoningLevel = reasoningLevel == null ? "" : reasoningLevel.strip();
		skill = skill == null ? "" : skill.strip();
	}

	SessionInput(String message, String clientMessageId, String mode, String model,
			List<AgentAttachment> attachments) {
		this(message, clientMessageId, mode, model, attachments, "", "");
	}

	SessionInput(String message, String clientMessageId, String mode, String model,
			List<AgentAttachment> attachments, String reasoningLevel) {
		this(message, clientMessageId, mode, model, attachments, reasoningLevel, "");
	}

	void validate(AgentInfo agent, boolean pdf, ModelInfo modelInfo) {
		check((!message.isBlank() || !skill.isEmpty()) && message.length() <= 65536
				&& clientMessageId.matches("[a-zA-Z0-9_.:-]{1,128}"));
		check(skill.isEmpty() || agent.skills().stream().anyMatch(item -> item.name().equals(skill)));
		check(mode.equals("queue") || mode.equals("steer"));
		check(model.isEmpty() || agent.models().contains(model));
		check(attachments.isEmpty() || mode.equals("queue"));
		validateAttachments(attachments, pdf);
		for (AgentAttachment file : attachments) {
			if (file.mimeType().startsWith("image/")) {
				check(modelInfo != null && modelInfo.vision());
			}
		}
	}

	static void validateAttachments(List<AgentAttachment> attachments, boolean pdf) {
		check(attachments != null && attachments.size() <= MAX_ATTACHMENTS);
		long bytes = 0;
		for (AgentAttachment file : attachments) {
			check(file != null && file.name() != null && file.name().matches("[^/\\\\\\p{Cntrl}]{1,255}"));
			byte[] data = file.data();
			int size = data.length;
			String mimeType = file.mimeType();
			if ("application/pdf".equals(mimeType)) {
				check(pdf && size >= 5 && data[0] == '%' && data[1] == 'P' && data[2] == 'D' && data[3] == 'F'
						&& data[4] == '-');
			}
			else {
				check(mimeType != null && TYPES.contains(mimeType));
			}
			bytes += size;
			check(size > 0 && bytes <= MAX_ATTACHMENT_BYTES);
		}
	}

	static void check(boolean valid) {
		if (!valid) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
		}
	}

}
