package io.github.springagentkit.autoconfigure;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import io.github.springagentkit.core.AgentDefinition;
import io.github.springagentkit.core.AgentSkill;
import io.github.springagentkit.core.AgentTools;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.context.ApplicationContext;
import org.springframework.core.io.Resource;

final class AgentCatalog {

	private final ApplicationContext context;
	private final AgentKitProperties properties;

	AgentCatalog(ApplicationContext context, AgentKitProperties properties) {
		this.context = context;
		this.properties = properties;
	}

	List<AgentDefinition> definitions() throws IOException {
		var definitions = new ArrayList<>(this.properties.getAgents());
		this.context.getBeanProvider(AgentDefinition.class).orderedStream().forEach(definitions::add);
		if (definitions.isEmpty()) {
			definitions.add(AgentDefinition.of("default", "Assistant", null, List.of()));
		}
		List<AgentDefinition> resolved = new ArrayList<>();
		for (AgentDefinition agent : definitions) {
			String prompt = agent.systemPrompt() == null ? this.properties.getSystemPrompt() : agent.systemPrompt();
			if (prompt != null && prompt.startsWith("classpath:")) {
				prompt = this.context.getResource(prompt).getContentAsString(StandardCharsets.UTF_8);
			}
			resolved.add(new AgentDefinition(agent.id(), agent.name(), prompt, agent.models(), agent.tools(),
					agent.skills(), agent.permissions(), agent.maxSteps(), agent.maxTokens(), agent.contextChars(),
					agent.timeoutSeconds(), agent.toolTimeoutSeconds(), agent.delegates(), agent.backgroundTools()));
		}
		return resolved;
	}

	Map<String, AgentSkill> skills(List<AgentDefinition> agents) throws IOException {
		Set<String> enabled = agents.stream().flatMap(a -> a.skills().stream()).collect(Collectors.toSet());
		Map<String, AgentSkill> skills = new HashMap<>();
		if (enabled.isEmpty()) {
			return skills;
		}
		var locations = new ArrayList<>(List.of("classpath*:/skills/*/SKILL.md"));
		if (this.properties.getSkillsDirectory() != null) {
			String root = Path.of(this.properties.getSkillsDirectory()).toRealPath().toUri().toString();
			locations.add(root + "*/SKILL.md");
		}
		for (String location : locations) {
			for (Resource resource : this.context.getResources(location)) {
				String path = resource.getURL().getPath();
				String parent = path.substring(0, path.lastIndexOf('/'));
				String name = parent.substring(parent.lastIndexOf('/') + 1);
				if (enabled.contains(name) && skills.putIfAbsent(name, AgentSkill.discover(name, resource)) != null) {
					throw new IllegalArgumentException("Duplicate skill: " + name);
				}
			}
		}
		return skills;
	}

	Map<String, ToolCallback> tools(List<AgentDefinition> agents) {
		Set<String> enabled = agents.stream().flatMap(a -> a.tools().stream()).collect(Collectors.toSet());
		Map<String, ToolCallback> tools = new HashMap<>();
		if (enabled.isEmpty()) {
			return tools;
		}
		var callbacks = new ArrayList<>(this.context.getBeansOfType(ToolCallback.class).values());
		for (ToolCallbackProvider provider : this.context.getBeansOfType(ToolCallbackProvider.class).values()) {
			callbacks.addAll(List.of(provider.getToolCallbacks()));
		}
		for (Object bean : this.context.getBeansWithAnnotation(AgentTools.class).values()) {
			var provider = MethodToolCallbackProvider.builder().toolObjects(bean).build();
			callbacks.addAll(List.of(provider.getToolCallbacks()));
		}
		for (ToolCallback callback : callbacks) {
			String name = callback.getToolDefinition().name();
			if (enabled.contains(name) && tools.putIfAbsent(name, callback) != null && tools.get(name) != callback) {
				throw new IllegalArgumentException("Duplicate tool: " + name);
			}
		}
		return tools;
	}

}
