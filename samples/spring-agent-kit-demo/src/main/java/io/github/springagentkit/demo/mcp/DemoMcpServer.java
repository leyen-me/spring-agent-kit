package io.github.springagentkit.demo.mcp;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema;
import tools.jackson.databind.json.JsonMapper;

/**
 * Standalone Java stdio MCP server for the demo. Intentionally not a Spring
 * bean: it is launched as a child process by the Spring AI MCP client in the
 * {@code mcp} profile.
 */
public final class DemoMcpServer {

	private DemoMcpServer() {
	}

	public static void main(String[] args) {
		var protocolOut = System.out;
		System.setOut(System.err);
		McpJsonMapper jsonMapper = new JacksonMcpJsonMapper(JsonMapper.builder().build());
		var transport = new StdioServerTransportProvider(jsonMapper, System.in, protocolOut);
		var tasks = new DemoTaskManager();
		Runtime.getRuntime().addShutdownHook(new Thread(tasks::close, "demo-mcp-shutdown"));
		var tool = McpSchema.Tool.builder("demo_add")
				.description("Add two numbers. Safe local demo tool served over MCP stdio.")
				.inputSchema(schema(properties("a", numberSchema("First addend"), "b", numberSchema("Second addend")),
						List.of("a", "b")))
				.build();
		var add = McpServerFeatures.SyncToolSpecification.builder()
				.tool(tool)
				.callHandler((exchange, request) -> call(request))
				.build();
		McpServer.sync(transport)
				.serverInfo("spring-agent-kit-demo-mcp", "0.1.0")
				.tools(add, submitTaskSpec(tasks), taskStatusSpec(tasks), taskResultSpec(tasks),
						taskCancelSpec(tasks), waitTaskSpec(tasks))
				.build();
	}

	private static McpServerFeatures.SyncToolSpecification submitTaskSpec(DemoTaskManager tasks) {
		Map<String, Object> properties = properties("seconds",
				Map.of("type", "number", "description", "Simulated task duration in seconds (1-120, default 5)",
						"minimum", 1, "maximum", 120),
				"label", Map.of("type", "string", "description", "Optional task label (max 100 chars)", "maxLength", 100));
		var tool = McpSchema.Tool.builder("demo_submit_task")
				.description("Submit an asynchronous demo task. Returns immediately with a taskId.")
				.inputSchema(schema(properties, List.of()))
				.build();
		return McpServerFeatures.SyncToolSpecification.builder()
				.tool(tool)
				.callHandler((exchange, request) -> submitTask(tasks, request))
				.build();
	}

	private static McpServerFeatures.SyncToolSpecification taskStatusSpec(DemoTaskManager tasks) {
		return taskTool("demo_task_status", "Read the non-blocking status/progress of a demo task.", tasks,
				DemoMcpServer::taskStatus);
	}

	private static McpServerFeatures.SyncToolSpecification taskResultSpec(DemoTaskManager tasks) {
		return taskTool("demo_task_result", "Read the non-blocking result/status of a demo task.", tasks,
				DemoMcpServer::taskResult);
	}

	private static McpServerFeatures.SyncToolSpecification taskCancelSpec(DemoTaskManager tasks) {
		return taskTool("demo_task_cancel", "Request cancellation of a running demo task.", tasks,
				DemoMcpServer::taskCancel);
	}

	private static McpServerFeatures.SyncToolSpecification waitTaskSpec(DemoTaskManager tasks) {
		Map<String, Object> properties = properties("taskId",
				Map.of("type", "string", "description", "Task ID returned by demo_submit_task", "minLength", 1,
						"maxLength", 128),
				"timeoutSeconds", Map.of("type", "number",
						"description", "Maximum wait time in seconds (1-10, default 5)", "minimum", 1, "maximum", 10));
		var tool = McpSchema.Tool.builder("demo_wait_task")
				.description("Wait up to a bounded timeout for a demo task to finish, then return its result/status.")
				.inputSchema(schema(properties, List.of("taskId")))
				.build();
		return McpServerFeatures.SyncToolSpecification.builder()
				.tool(tool)
				.callHandler((exchange, request) -> waitTask(tasks, request))
				.build();
	}

	private static McpServerFeatures.SyncToolSpecification taskTool(String name, String description,
			DemoTaskManager tasks,
			java.util.function.BiFunction<DemoTaskManager, McpSchema.CallToolRequest, McpSchema.CallToolResult> handler) {
		Map<String, Object> properties = properties("taskId",
				Map.of("type", "string", "description", "Task ID returned by demo_submit_task", "minLength", 1,
						"maxLength", 128));
		var tool = McpSchema.Tool.builder(name)
				.description(description)
				.inputSchema(schema(properties, List.of("taskId")))
				.build();
		return McpServerFeatures.SyncToolSpecification.builder()
				.tool(tool)
				.callHandler((exchange, request) -> handler.apply(tasks, request))
				.build();
	}

	static McpSchema.CallToolResult call(McpSchema.CallToolRequest request) {
		try {
			Map<String, Object> arguments = arguments(request);
			allowOnly(arguments, Set.of("a", "b"));
			return text(add(arguments.get("a"), arguments.get("b")));
		}
		catch (IllegalArgumentException ex) {
			return toolError(ex.getMessage() == null ? "Invalid arguments" : ex.getMessage());
		}
	}

	static McpSchema.CallToolResult submitTask(DemoTaskManager tasks, McpSchema.CallToolRequest request) {
		try {
			Map<String, Object> arguments = arguments(request);
			allowOnly(arguments, Set.of("seconds", "label"));
			double seconds = number(arguments, "seconds", 5, 1, 120);
			String label = string(arguments, "label", false, 100);
			DemoTaskManager.TaskInfo info = tasks.submit(Duration.ofMillis(Math.round(seconds * 1000)), label);
			return text("Task submitted asynchronously. taskId=" + info.id() + " status=" + info.state()
					+ " label=\"" + info.label() + "\". Use demo_task_status, demo_task_result, demo_wait_task,"
					+ " or demo_task_cancel with this taskId.");
		}
		catch (IllegalArgumentException | IllegalStateException ex) {
			return toolError(ex.getMessage() == null ? "Invalid task request" : ex.getMessage());
		}
	}

	static McpSchema.CallToolResult taskStatus(DemoTaskManager tasks, McpSchema.CallToolRequest request) {
		try {
			Map<String, Object> arguments = arguments(request);
			allowOnly(arguments, Set.of("taskId"));
			String taskId = string(arguments, "taskId", true, 128);
			return text(formatStatus(tasks.status(taskId)));
		}
		catch (IllegalArgumentException ex) {
			return toolError(ex.getMessage());
		}
	}

	static McpSchema.CallToolResult taskResult(DemoTaskManager tasks, McpSchema.CallToolRequest request) {
		try {
			Map<String, Object> arguments = arguments(request);
			allowOnly(arguments, Set.of("taskId"));
			String taskId = string(arguments, "taskId", true, 128);
			return text(resultText(tasks.status(taskId)));
		}
		catch (IllegalArgumentException ex) {
			return toolError(ex.getMessage());
		}
	}

	static McpSchema.CallToolResult taskCancel(DemoTaskManager tasks, McpSchema.CallToolRequest request) {
		try {
			Map<String, Object> arguments = arguments(request);
			allowOnly(arguments, Set.of("taskId"));
			String taskId = string(arguments, "taskId", true, 128);
			DemoTaskManager.CancelResult outcome = tasks.cancel(taskId);
			return switch (outcome.status()) {
				case REQUESTED -> text("Cancellation requested for task " + taskId + ". "
						+ formatStatus(outcome.task()));
				case UNKNOWN -> text("Task " + taskId + " is unknown.");
				case ALREADY_FINISHED -> text("Task " + taskId + " is already " + outcome.task().state()
						+ "; completed work was not undone. " + formatStatus(outcome.task()));
			};
		}
		catch (IllegalArgumentException ex) {
			return toolError(ex.getMessage());
		}
	}

	static McpSchema.CallToolResult waitTask(DemoTaskManager tasks, McpSchema.CallToolRequest request) {
		try {
			Map<String, Object> arguments = arguments(request);
			allowOnly(arguments, Set.of("taskId", "timeoutSeconds"));
			String taskId = string(arguments, "taskId", true, 128);
			double timeoutSeconds = number(arguments, "timeoutSeconds", 5, 1, 10);
			DemoTaskManager.TaskInfo info;
			try {
				info = tasks.waitFor(taskId, Duration.ofMillis(Math.round(timeoutSeconds * 1000)));
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				return toolError("Interrupted while waiting for task " + taskId);
			}
			if ("running".equals(info.state())) {
				return text("Timed out after " + formatSeconds(Math.round(timeoutSeconds * 1000))
						+ "s; task is still running. " + formatStatus(info));
			}
			return text(resultText(info));
		}
		catch (IllegalArgumentException ex) {
			return toolError(ex.getMessage());
		}
	}

	public static String add(Object a, Object b) {
		if (!(a instanceof Number) || !(b instanceof Number)) {
			throw new IllegalArgumentException("Arguments a and b must be numbers");
		}
		try {
			BigDecimal left = new BigDecimal(a.toString());
			BigDecimal right = new BigDecimal(b.toString());
			BigDecimal sum = left.add(right);
			return plain(left) + " + " + plain(right) + " = " + plain(sum);
		}
		catch (NumberFormatException ex) {
			throw new IllegalArgumentException("Arguments a and b must be finite numbers");
		}
	}

	private static String formatStatus(DemoTaskManager.TaskInfo info) {
		if ("unknown".equals(info.state())) {
			return "Task " + info.id() + " is unknown.";
		}
		StringBuilder status = new StringBuilder();
		status.append("taskId=").append(info.id()).append(" status=").append(info.state()).append(" progress=")
				.append(info.progress()).append("% label=\"").append(info.label()).append("\" elapsed=")
				.append(formatSeconds(info.elapsedMillis())).append("s remaining=")
				.append(formatSeconds(info.remainingMillis())).append("s");
		return status.toString();
	}

	private static String resultText(DemoTaskManager.TaskInfo info) {
		return switch (info.state()) {
			case "succeeded" -> info.result();
			case "running" -> "Task " + info.id() + " is still running. " + formatStatus(info);
			case "cancelled" -> "Task " + info.id() + " was cancelled. " + formatStatus(info);
			case "failed" -> info.result().isBlank() ? "Task " + info.id() + " failed." : info.result();
			default -> "Task " + info.id() + " is unknown.";
		};
	}

	private static McpSchema.CallToolResult text(String text) {
		return McpSchema.CallToolResult.builder(List.of()).addTextContent(text).isError(false).build();
	}

	private static McpSchema.CallToolResult toolError(String message) {
		return McpSchema.CallToolResult.builder(List.of()).addTextContent(message).isError(true).build();
	}

	private static Map<String, Object> arguments(McpSchema.CallToolRequest request) {
		Map<String, Object> arguments = request.arguments();
		return arguments == null ? Map.of() : arguments;
	}

	private static void allowOnly(Map<String, Object> arguments, Set<String> allowed) {
		for (String key : arguments.keySet()) {
			if (!allowed.contains(key)) {
				throw new IllegalArgumentException("Unexpected argument: " + key);
			}
		}
	}

	private static double number(Map<String, Object> arguments, String key, double defaultValue, double min, double max) {
		Object value = arguments.get(key);
		if (value == null) {
			return defaultValue;
		}
		if (!(value instanceof Number number)) {
			throw new IllegalArgumentException(key + " must be a number");
		}
		double result = number.doubleValue();
		if (!Double.isFinite(result) || result < min || result > max) {
			throw new IllegalArgumentException(key + " must be between " + (int) min + " and " + (int) max);
		}
		return result;
	}

	private static String string(Map<String, Object> arguments, String key, boolean required, int maxLength) {
		Object value = arguments.get(key);
		if (value == null) {
			if (required) {
				throw new IllegalArgumentException(key + " is required");
			}
			return "";
		}
		if (!(value instanceof String text)) {
			throw new IllegalArgumentException(key + " must be a string");
		}
		String stripped = text.strip();
		if (required && stripped.isEmpty()) {
			throw new IllegalArgumentException(key + " must not be blank");
		}
		if (stripped.length() > maxLength) {
			throw new IllegalArgumentException(key + " must be at most " + maxLength + " characters");
		}
		return stripped;
	}

	private static Map<String, Object> schema(Map<String, Object> properties, List<String> required) {
		Map<String, Object> schema = new LinkedHashMap<>();
		schema.put("type", "object");
		schema.put("properties", properties);
		if (!required.isEmpty()) {
			schema.put("required", required);
		}
		schema.put("additionalProperties", false);
		return schema;
	}

	private static Map<String, Object> properties(Object... pairs) {
		Map<String, Object> properties = new LinkedHashMap<>();
		for (int i = 0; i < pairs.length; i += 2) {
			properties.put((String) pairs[i], pairs[i + 1]);
		}
		return properties;
	}

	private static Map<String, Object> numberSchema(String description) {
		return Map.of("type", "number", "description", description);
	}

	private static String formatSeconds(long millis) {
		return DemoTaskManager.formatSeconds(millis);
	}

	private static String plain(BigDecimal value) {
		return value.stripTrailingZeros().toPlainString();
	}

}
