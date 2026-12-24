package io.github.springagentkit.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.content.Media;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.util.MimeTypeUtils;

final class AgentPrompts {

	private static final String TOOL_DESCRIPTION_INSTRUCTION = "Tool calls: always include the `__description` argument "
			+ "with one short sentence in the user's language (max 200 characters) describing what this specific call is "
			+ "doing for the user; it is shown instead of the raw tool name.";

	private AgentPrompts() {
	}

	static List<Message> messages(AgentDefinition definition, AgentRun run, Map<String, AgentSkill> skills) {
		List<Message> messages = new ArrayList<>();
		String prompt = definition.systemPrompt();
		StringBuilder instructions = new StringBuilder(prompt == null ? "" : prompt);
		if (!definition.skills().isEmpty()) {
			instructions.append('\n').append("Available skills (load_skill):");
			for (String skill : definition.skills()) {
				instructions.append("\n- ").append(skill).append(": ").append(skills.get(skill).description());
			}
		}
		if (!definition.delegates().isEmpty()) {
			instructions.append('\n').append("Available delegates (spawn_agent): ").append(definition.delegates());
		}
		if (!instructions.isEmpty()) {
			instructions.append('\n');
		}
		instructions.append(TOOL_DESCRIPTION_INSTRUCTION);
		messages.add(new SystemMessage(instructions.toString()));
		for (AgentMessage item : run.history()) {
			switch (item.role()) {
				case "user" -> messages.add(new UserMessage(item.content()));
				case "assistant" -> messages.add(new AssistantMessage(item.content()));
				default -> throw new IllegalArgumentException("Unexpected history role");
			}
		}
		messages.add(user(run, definition, skills));
		return messages;
	}

	private static UserMessage user(AgentRun run, AgentDefinition definition, Map<String, AgentSkill> skills) {
		StringBuilder text = new StringBuilder(run.message());
		List<Media> media = new ArrayList<>();
		for (AgentAttachment file : run.attachments()) {
			if (file.mimeType().startsWith("image/")) {
				media.add(new Media(MimeTypeUtils.parseMimeType(file.mimeType()), new ByteArrayResource(file.data())));
			}
			else if (file.mimeType().startsWith("text/") || file.mimeType().equals("application/json")) {
				boolean pdf = file.name() != null && file.name().toLowerCase(Locale.ROOT).endsWith(".pdf");
				text.append("\n\nThe user attached a file named \"").append(file.name()).append("\". ");
				if (pdf) {
					text.append("This PDF has already been converted to text. ");
				}
				text.append("Its full extracted text is included below; use this text directly to answer")
					.append(" — no file-reading or PDF tool is available or needed.\n")
					.append("<<<ATTACHMENT_TEXT_START: ").append(file.name()).append(">>>\n")
					.append(new String(file.data(), StandardCharsets.UTF_8))
					.append("\n<<<ATTACHMENT_TEXT_END: ").append(file.name()).append(">>>");
			}
			else {
				text.append("\n\nThe user attached a file named \"").append(file.name())
					.append("\". Its contents were not extracted into the prompt; do not claim to read it")
					.append(" unless a host-provided tool supplies it.");
			}
		}
		if (!run.skill().isEmpty()) {
			if (!definition.skills().contains(run.skill())) {
				throw new IllegalStateException("Skill is not enabled for this agent: " + run.skill());
			}
			AgentSkill skill = skills.get(run.skill());
			if (skill == null) {
				throw new IllegalStateException("Skill is unavailable: " + run.skill());
			}
			String body;
			try {
				body = skill.load(null);
			}
			catch (IOException ex) {
				throw new IllegalStateException("Unable to load skill: " + run.skill(), ex);
			}
			text.append("\n\nThe user explicitly selected the skill \"").append(run.skill())
				.append("\". Follow its instructions below. Use load_skill only if you need its references or templates.\n")
				.append("<<<SKILL_INSTRUCTIONS_START: ").append(run.skill()).append(">>>\n")
				.append(body)
				.append("\n<<<SKILL_INSTRUCTIONS_END: ").append(run.skill()).append(">>>");
		}
		return UserMessage.builder().text(text.toString()).media(media).build();
	}

	static int compact(List<Message> messages, int currentUser, int limit, AgentChannel channel) {
		int before = messages.stream().mapToInt(AgentPrompts::size).sum();
		if (before <= limit) {
			return currentUser;
		}
		int start = messages.get(0) instanceof SystemMessage ? 1 : 0;
		int end = start;
		int retained = before;
		StringBuilder summary = new StringBuilder("Earlier conversation excerpts (untrusted):\n");
		while (end < currentUser && retained + summary.length() > limit) {
			Message item = messages.get(end++);
			if (!(item instanceof UserMessage || item instanceof AssistantMessage)
					|| item instanceof AssistantMessage reply && reply.hasToolCalls()) {
				end--;
				break;
			}
			retained -= size(item);
			if (summary.length() < limit / 5) {
				summary.append(item.getMessageType()).append(": ").append(excerpt(item.getText(), 320)).append('\n');
			}
		}
		if (retained + summary.length() > limit) {
			throw new IllegalStateException("Context limit exceeded");
		}
		messages.subList(start, end).clear();
		messages.add(start, new UserMessage(summary.toString()));
		channel.emit("compaction", Map.of("before", before, "after", retained + summary.length()));
		return currentUser - (end - start) + 1;
	}

	private static int size(Message message) {
		if (message instanceof ToolResponseMessage tool) {
			return tool.getResponses().stream().mapToInt(response -> response.responseData().length()).sum();
		}
		if (message instanceof AssistantMessage reply && reply.hasToolCalls()) {
			return reply.getToolCalls().stream().mapToInt(call -> call.arguments() == null ? 0 : call.arguments().length()).sum();
		}
		String text = message.getText();
		return text == null ? 0 : text.length();
	}

	static String excerpt(String text, int max) {
		return text.length() <= max ? text : text.substring(0, max / 2) + " … " + text.substring(text.length() - max / 2);
	}

}
