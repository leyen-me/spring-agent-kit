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
		String reasoningLevel) {

	private static final Set<String> TYPES = Set.of("text/plain", "text/markdown", "text/csv", "application/json",
			"image/png", "image/jpeg", "image/webp");

	SessionInput {
		message = message == null ? "" : message.strip();
		clientMessageId = clientMessageId == null ? UUID.randomUUID().toString() : clientMessageId;
		mode = mode == null ? "queue" : mode;
		model = model == null ? "" : model;
		attachments = attachments == null ? List.of() : List.copyOf(attachments);
		reasoningLevel = reasoningLevel == null ? "" : reasoningLevel.strip();
	}

	SessionInput(String message, String clientMessageId, String mode, String model,
			List<AgentAttachment> attachments) {
		this(message, clientMessageId, mode, model, attachments, "");
	}

	void validate(AgentInfo agent, boolean pdf, ModelInfo modelInfo) {
		check(!message.isBlank() && message.length() <= 65536 && clientMessageId.matches("[a-zA-Z0-9_.:-]{1,128}"));
		check(mode.equals("queue") || mode.equals("steer"));
		check(model.isEmpty() || agent.models().contains(model));
		check(attachments.size() <= 4 && (attachments.isEmpty() || mode.equals("queue")));
		long bytes = 0;
		for (AgentAttachment file : attachments) {
			check(file.name() != null && file.name().matches("[^/\\\\\\p{Cntrl}]{1,255}"));
			byte[] data = file.data();
			int size = data.length;
			if ("application/pdf".equals(file.mimeType())) {
				check(pdf && size >= 5 && data[0] == '%' && data[1] == 'P' && data[2] == 'D' && data[3] == 'F'
						&& data[4] == '-');
			}
			else {
				check(file.mimeType() != null && TYPES.contains(file.mimeType()));
				if (file.mimeType().startsWith("image/")) {
					check(modelInfo != null && modelInfo.vision());
				}
			}
			bytes += size;
			check(size > 0 && bytes <= 5 * 1024 * 1024);
		}
	}

	static void check(boolean valid) {
		if (!valid) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
		}
	}

}
