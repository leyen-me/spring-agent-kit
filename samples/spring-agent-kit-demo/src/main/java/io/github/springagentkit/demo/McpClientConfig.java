package io.github.springagentkit.demo;

import io.modelcontextprotocol.spec.McpSchema;
import org.springframework.ai.mcp.McpConnectionInfo;
import org.springframework.ai.mcp.McpToolNamePrefixGenerator;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class McpClientConfig {

	static final String PREFIX = "mcp_";

	static final int MAX_TOOL_NAME_LENGTH = 64;

	@Bean
	McpToolNamePrefixGenerator mcpToolNamePrefixGenerator() {
		return McpClientConfig::prefixedToolName;
	}

	static String prefixedToolName(McpConnectionInfo connection, McpSchema.Tool tool) {
		String name = tool == null || tool.name() == null ? "" : tool.name();
		String sanitized = name.replaceAll("[^a-zA-Z0-9_-]", "_");
		if (sanitized.isBlank()) {
			sanitized = "tool";
		}
		String prefixed = PREFIX + sanitized;
		return prefixed.length() <= MAX_TOOL_NAME_LENGTH ? prefixed
				: prefixed.substring(0, MAX_TOOL_NAME_LENGTH);
	}

}
