package io.github.springagentkit.demo.mcp;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
		var tool = McpSchema.Tool.builder("demo_add")
				.description("Add two numbers. Safe local demo tool served over MCP stdio.")
				.inputSchema(schema())
				.build();
		var specification = McpServerFeatures.SyncToolSpecification.builder()
				.tool(tool)
				.callHandler((exchange, request) -> call(request))
				.build();
		McpServer.sync(transport)
				.serverInfo("spring-agent-kit-demo-mcp", "0.1.0")
				.tools(specification)
				.build();
	}

	static Map<String, Object> schema() {
		Map<String, Object> properties = new LinkedHashMap<>();
		properties.put("a", Map.of("type", "number", "description", "First addend"));
		properties.put("b", Map.of("type", "number", "description", "Second addend"));
		Map<String, Object> schema = new LinkedHashMap<>();
		schema.put("type", "object");
		schema.put("properties", properties);
		schema.put("required", List.of("a", "b"));
		schema.put("additionalProperties", false);
		return schema;
	}

	static McpSchema.CallToolResult call(McpSchema.CallToolRequest request) {
		try {
			Map<String, Object> arguments = request.arguments();
			if (arguments == null) {
				throw new IllegalArgumentException("Arguments a and b are required");
			}
			return McpSchema.CallToolResult.builder(List.of())
					.addTextContent(add(arguments.get("a"), arguments.get("b")))
					.isError(false)
					.build();
		}
		catch (IllegalArgumentException ex) {
			return McpSchema.CallToolResult.builder(List.of())
					.addTextContent(ex.getMessage() == null ? "Invalid arguments" : ex.getMessage())
					.isError(true)
					.build();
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

	private static String plain(BigDecimal value) {
		return value.stripTrailingZeros().toPlainString();
	}

}
