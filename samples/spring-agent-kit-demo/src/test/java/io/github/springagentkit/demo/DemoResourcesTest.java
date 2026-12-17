package io.github.springagentkit.demo;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import io.github.springagentkit.core.AgentSkill;
import io.github.springagentkit.demo.mcp.DemoMcpServer;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.Test;

import org.springframework.core.io.ClassPathResource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DemoResourcesTest {

	@Test
	void shipsDemoSkillAndMcpServerResources() throws Exception {
		String skill = new ClassPathResource("skills/demo-guide/SKILL.md")
				.getContentAsString(StandardCharsets.UTF_8);
		assertThat(skill).startsWith("---").contains("description:").contains("load_skill");
		var discovered = AgentSkill.discover("demo-guide", new ClassPathResource("skills/demo-guide/SKILL.md"));
		assertThat(discovered.description()).contains("Demo 使用指南");
		assertThat(discovered.load("references/format.md")).contains("示例报告格式");
		String writerSkill = new ClassPathResource("skills/demo-writer/SKILL.md")
				.getContentAsString(StandardCharsets.UTF_8);
		assertThat(writerSkill).startsWith("---").contains("description:");
		assertThat(AgentSkill.discover("demo-writer", new ClassPathResource("skills/demo-writer/SKILL.md"))
				.description()).contains("写作与润色指南");
		String appConfig = new ClassPathResource("application.yml").getContentAsString(StandardCharsets.UTF_8);
		assertThat(appConfig).contains("id: default", "name: 通用助手", "skills: [demo-guide]", "id: writer",
				"name: 写作助手", "system-prompt:", "skills: [demo-writer]", "enabled: true",
				"request-timeout: 30s", "DemoMcpServer", "PropertiesLauncher", "MCP_DEMO_JAVA", "MCP_DEMO_JAR",
				"mcp_demo_add", "mcp_demo_submit_task", "mcp_demo_task_status", "mcp_demo_task_result",
				"mcp_demo_task_cancel", "mcp_demo_wait_task", "mcp_demo_add: ALLOW",
				"mcp_demo_submit_task: ALLOW", "mcp_demo_task_status: ALLOW", "mcp_demo_task_result: ALLOW",
				"mcp_demo_task_cancel: ALLOW", "mcp_demo_wait_task: ALLOW")
				.doesNotContain("DEMO_DEFAULT_TOOLS", "demo.default-tools");
		assertThat(Files.exists(Path.of("src/main/resources/application-mcp.yml"))).isFalse();
		assertThat(DemoMcpServer.add(2, 3.5)).isEqualTo("2 + 3.5 = 5.5");
		assertThat(DemoMcpServer.add(2, 3)).isEqualTo("2 + 3 = 5");
		assertThatThrownBy(() -> DemoMcpServer.add("x", 1)).isInstanceOf(IllegalArgumentException.class);
		assertThat(toolName("demo_add")).isEqualTo("mcp_demo_add");
		assertThat(toolName("bad.name / with space")).isEqualTo("mcp_bad_name___with_space");
		assertThat(toolName("x".repeat(100))).hasSize(McpClientConfig.MAX_TOOL_NAME_LENGTH).startsWith("mcp_");
	}

	private static String toolName(String name) {
		return McpClientConfig.prefixedToolName(null, McpSchema.Tool.builder(name)
				.description("test")
				.inputSchema(Map.of("type", "object"))
				.build());
	}

}
