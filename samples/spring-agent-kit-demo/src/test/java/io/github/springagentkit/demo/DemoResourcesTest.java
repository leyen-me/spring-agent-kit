package io.github.springagentkit.demo;

import java.nio.charset.StandardCharsets;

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
		assertThat(DemoMcpServer.add(2, 3.5)).isEqualTo("2 + 3.5 = 5.5");
		assertThat(DemoMcpServer.add(2, 3)).isEqualTo("2 + 3 = 5");
		assertThatThrownBy(() -> DemoMcpServer.add("x", 1)).isInstanceOf(IllegalArgumentException.class);
		String mcpConfig = new ClassPathResource("application-mcp.yml").getContentAsString(StandardCharsets.UTF_8);
		assertThat(mcpConfig).contains("DemoMcpServer", "PropertiesLauncher", "request-timeout: 30s", "mcp_demo_add",
				"mcp_demo_submit_task", "mcp_demo_task_status", "mcp_demo_task_result", "mcp_demo_task_cancel",
				"mcp_demo_wait_task", "mcp_demo_add: ALLOW", "mcp_demo_submit_task: ALLOW",
				"mcp_demo_task_status: ALLOW", "mcp_demo_task_result: ALLOW", "mcp_demo_task_cancel: ALLOW",
				"mcp_demo_wait_task: ALLOW").doesNotContain("tools: [demo_add]");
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
