package io.github.springagentkit.demo.mcp;

import java.util.Map;

import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DemoMcpServerTest {

	@Test
	void validatesToolArgumentsAndHandlesUnknownTasksSafely() {
		try (var tasks = new DemoTaskManager()) {
			assertThat(DemoMcpServer.submitTask(tasks, request("demo_submit_task", Map.of("seconds", 0))).isError())
					.isTrue();
			assertThat(DemoMcpServer.submitTask(tasks, request("demo_submit_task", Map.of("seconds", 121))).isError())
					.isTrue();
			assertThat(DemoMcpServer.submitTask(tasks, request("demo_submit_task",
					Map.of("seconds", 1, "label", "x".repeat(101)))).isError()).isTrue();
			assertThat(DemoMcpServer.submitTask(tasks, request("demo_submit_task",
					Map.of("seconds", 1, "extra", true))).isError()).isTrue();
			assertThat(DemoMcpServer.submitTask(tasks, request("demo_submit_task",
					Map.of("seconds", "1"))).isError()).isTrue();

			assertThat(DemoMcpServer.taskStatus(tasks, request("demo_task_status", Map.of())).isError()).isTrue();
			assertThat(DemoMcpServer.taskStatus(tasks, request("demo_task_status",
					Map.of("taskId", "missing"))).content().toString()).contains("unknown");
			assertThat(DemoMcpServer.taskResult(tasks, request("demo_task_result",
					Map.of("taskId", "missing"))).content().toString()).contains("unknown");
			assertThat(DemoMcpServer.taskCancel(tasks, request("demo_task_cancel",
					Map.of("taskId", "missing"))).content().toString()).contains("unknown");
			assertThat(DemoMcpServer.waitTask(tasks, request("demo_wait_task",
					Map.of("taskId", "missing", "timeoutSeconds", 11))).isError()).isTrue();

			var submitted = DemoMcpServer.submitTask(tasks, request("demo_submit_task",
					Map.of("seconds", 5, "label", "validation")));
			assertThat(submitted.isError()).isFalse();
			String text = submitted.content().get(0).toString();
			assertThat(text).contains("taskId=");
			String taskId = text.replaceAll("(?s).*taskId=([0-9a-f-]+).*", "$1");
			assertThat(DemoMcpServer.taskStatus(tasks, request("demo_task_status", Map.of("taskId", taskId)))
					.content().toString()).contains("running");
			assertThat(DemoMcpServer.taskResult(tasks, request("demo_task_result", Map.of("taskId", taskId)))
					.content().toString()).contains("still running");
			assertThat(DemoMcpServer.taskCancel(tasks, request("demo_task_cancel", Map.of("taskId", taskId)))
					.content().toString()).contains("Cancellation requested");
			assertThat(DemoMcpServer.taskCancel(tasks, request("demo_task_cancel", Map.of("taskId", taskId)))
					.content().toString()).contains("already cancelled");
		}
	}

	private static McpSchema.CallToolRequest request(String name, Map<String, Object> arguments) {
		return new McpSchema.CallToolRequest(name, arguments);
	}

}
