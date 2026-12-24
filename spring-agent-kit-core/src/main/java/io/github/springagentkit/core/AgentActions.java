package io.github.springagentkit.core;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;

public final class AgentActions {

	private final AgentChannel channel;

	private AgentActions(AgentChannel channel) {
		this.channel = channel;
	}

	static List<ToolCallback> actions(AgentChannel channel, AgentDefinition agent, Map<String, AgentSkill> skills,
			AgentTasks tasks, BiFunction<String, String, String> delegate) {
		List<Object> actions = new ArrayList<>();
		actions.add(new AgentActions(channel));
		if (!agent.backgroundTools().isEmpty()) {
			actions.add(tasks);
		}
		if (!agent.skills().isEmpty()) {
			actions.add(new SkillLoader(agent.skills(), skills));
		}
		if (delegate != null && !agent.delegates().isEmpty()) {
			actions.add(new Delegate(agent.delegates(), delegate));
		}
		return Arrays.asList(MethodToolCallbackProvider.builder().toolObjects(actions.toArray()).build().getToolCallbacks());
	}

	public record Question(
			@ToolParam(description = "Optional short header label (max 120 characters).", required = false) String header,
			@ToolParam(description = "Question text to show the user (required, max 4000 characters).") String question,
			@ToolParam(description = "Selectable options (max 16); may be empty for free-text-only questions.",
					required = false) List<Option> options,
			@ToolParam(description = "Allow selecting multiple options (default false).", required = false) Boolean multiple) {
	}

	public record Option(
			@ToolParam(description = "Required option label (max 512 characters).") String label,
			@ToolParam(description = "Optional option description (max 2000 characters).", required = false) String description) {
	}

	@Tool(description = "Ask the user one or more structured questions and wait for replies. Provide 1-8 questions; each has an optional short header, required question text, optional selectable options with label and description (up to 16), and an optional multiple-selection flag. The frontend collects answers in question order and returns a JSON array of answer strings such as [\"answer 1\",\"answer 2\"]; legacy clients may return a single answer string as-is.")
	public String ask_question(
			@ToolParam(description = "One to eight questions to ask, in display order.") List<Question> questions) {
		if (questions == null || questions.isEmpty() || questions.size() > 8) {
			throw new IllegalArgumentException("Invalid questions");
		}
		List<Map<String, Object>> normalized = new ArrayList<>();
		for (Question question : questions) {
			if (question == null) {
				throw new IllegalArgumentException("Invalid question");
			}
			String header = question.header() == null ? "" : question.header();
			String text = question.question();
			if (header.length() > 120 || text == null || text.isBlank() || text.length() > 4000) {
				throw new IllegalArgumentException("Invalid question");
			}
			List<Option> options = question.options() == null ? List.of() : question.options();
			if (options.size() > 16) {
				throw new IllegalArgumentException("Too many options");
			}
			List<Map<String, String>> mapped = new ArrayList<>();
			for (Option option : options) {
				if (option == null) {
					throw new IllegalArgumentException("Invalid option");
				}
				String label = option.label();
				String description = option.description() == null ? "" : option.description();
				if (label == null || label.isBlank() || label.length() > 512 || description.length() > 2000) {
					throw new IllegalArgumentException("Invalid option");
				}
				Map<String, String> item = new LinkedHashMap<>();
				item.put("label", label);
				item.put("description", description);
				mapped.add(item);
			}
			Map<String, Object> item = new LinkedHashMap<>();
			item.put("header", header);
			item.put("question", text);
			item.put("options", List.copyOf(mapped));
			item.put("multiple", Boolean.TRUE.equals(question.multiple()));
			item.put("custom", true);
			normalized.add(item);
		}
		return this.channel.ask("question", Map.of("questions", List.copyOf(normalized)));
	}

	@Tool(description = "Show or update the user-visible plan as a Markdown checklist with task statuses.")
	public String todo_write(String text) {
		if (text == null || text.isBlank() || text.length() > 8000) {
			throw new IllegalArgumentException("Invalid plan");
		}
		this.channel.emit("plan", Map.of("text", text));
		return "Updated";
	}

	@Tool(description = "Get the current UTC time.")
	public String current_time() {
		return Instant.now().toString();
	}

	private record SkillLoader(List<String> allowed, Map<String, AgentSkill> skills) {

		@Tool(description = "Load instructions for a skill by its exact name. Optionally read a named references/ or templates/ text file.")
		public String load_skill(String name, @ToolParam(required = false) String reference) throws IOException {
			if (!this.allowed.contains(name)) {
				throw new IllegalArgumentException("Unknown skill");
			}
			return this.skills.get(name).load(reference);
		}

	}

	private record Delegate(List<String> allowed, BiFunction<String, String, String> run) {

		@Tool(description = "Delegate one self-contained task to a listed agent and await its result.")
		public String spawn_agent(String agentId, String task) {
			if (!this.allowed.contains(agentId) || task == null || task.isBlank()) {
				throw new IllegalArgumentException("Invalid delegation");
			}
			return this.run.apply(agentId, task);
		}

	}

}
