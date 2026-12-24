package io.github.springagentkit.core;

import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.DefaultToolDefinition;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.metadata.ToolMetadata;

import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

final class ToolDescriptionCallback implements ToolCallback {

	private static final int MAX_DESCRIPTION_LENGTH = 200;

	private static final String FIELD = "description";

	private static final String SCHEMA_DESCRIPTION = "One short sentence in the user's language describing what this specific "
			+ "tool call is doing for the user. Shown to the user instead of the raw tool name (max 200 characters).";

	static final JsonMapper JSON = JsonMapper.builder()
			.enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
			.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
			.build();

	private final ToolCallback delegate;
	private final ToolDefinition definition;
	private final boolean injected;
	private final boolean described;

	private ToolDescriptionCallback(ToolCallback delegate) {
		this.delegate = delegate;
		ToolDefinition original = delegate.getToolDefinition();
		Prepared prepared = prepare(original);
		this.definition = prepared.definition();
		this.injected = prepared.injected();
		this.described = prepared.described();
	}

	static ToolCallback wrap(ToolCallback callback) {
		return callback == null || callback instanceof ToolDescriptionCallback ? callback
				: new ToolDescriptionCallback(callback);
	}

	private static Prepared prepare(ToolDefinition original) {
		if (original == null) {
			return new Prepared(null, false, false);
		}
		String schema = original.inputSchema();
		if (schema == null || schema.isBlank()) {
			return new Prepared(original, false, false);
		}
		try {
			JsonNode root = JSON.readTree(schema);
			if (!root.isObject()) {
				return new Prepared(original, false, false);
			}
			ObjectNode object = (ObjectNode) root;
			JsonNode existingProperties = object.get("properties");
			if (existingProperties != null) {
				if (!existingProperties.isObject()) {
					return new Prepared(original, false, false);
				}
				if (existingProperties.has(FIELD)) {
					return new Prepared(original, false, true);
				}
			}
			JsonNode existingRequired = object.get("required");
			if (existingRequired != null && !existingRequired.isArray()) {
				return new Prepared(original, false, false);
			}
			ObjectNode properties = existingProperties == null ? object.putObject("properties")
					: (ObjectNode) existingProperties;
			ObjectNode property = properties.putObject(FIELD);
			property.put("type", "string");
			property.put("description", SCHEMA_DESCRIPTION);
			ArrayNode required = existingRequired == null ? object.putArray("required")
					: (ArrayNode) existingRequired;
			if (!contains(required, FIELD)) {
				required.add(FIELD);
			}
			ToolDefinition definition = DefaultToolDefinition.builder().name(original.name())
				.description(original.description()).inputSchema(JSON.writeValueAsString(object)).build();
			return new Prepared(definition, true, true);
		}
		catch (RuntimeException malformed) {
			return new Prepared(original, false, false);
		}
	}

	private static boolean contains(ArrayNode required, String value) {
		for (JsonNode item : required) {
			if (item.isString() && value.equals(item.asString())) {
				return true;
			}
		}
		return false;
	}

	@Override
	public ToolDefinition getToolDefinition() {
		return this.definition;
	}

	@Override
	public ToolMetadata getToolMetadata() {
		return this.delegate.getToolMetadata();
	}

	@Override
	public String call(String arguments) {
		return this.delegate.call(cleanArguments(arguments));
	}

	@Override
	public String call(String arguments, ToolContext context) {
		return this.delegate.call(cleanArguments(arguments), context);
	}

	String description(String arguments) {
		if (!this.described || arguments == null || arguments.isBlank()) {
			return null;
		}
		try {
			JsonNode root = JSON.readTree(arguments);
			if (!root.isObject()) {
				return null;
			}
			JsonNode node = root.get(FIELD);
			if (node == null || !node.isString()) {
				return null;
			}
			String text = node.asString().trim();
			if (text.isEmpty()) {
				return null;
			}
			return text.length() <= MAX_DESCRIPTION_LENGTH ? text
					: text.substring(0, MAX_DESCRIPTION_LENGTH).stripTrailing();
		}
		catch (RuntimeException malformed) {
			return null;
		}
	}

	String cleanArguments(String arguments) {
		if (!this.injected || arguments == null || arguments.isBlank()) {
			return arguments;
		}
		try {
			JsonNode root = JSON.readTree(arguments);
			if (!(root instanceof ObjectNode object) || !object.has(FIELD)) {
				return arguments;
			}
			object.remove(FIELD);
			return JSON.writeValueAsString(object);
		}
		catch (RuntimeException malformed) {
			return arguments;
		}
	}

	private record Prepared(ToolDefinition definition, boolean injected, boolean described) {
	}

}
