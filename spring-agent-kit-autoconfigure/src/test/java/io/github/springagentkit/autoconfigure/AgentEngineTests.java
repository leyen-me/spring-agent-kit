package io.github.springagentkit.autoconfigure;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import io.github.springagentkit.core.AgentAttachment;
import io.github.springagentkit.core.AgentChannel;
import io.github.springagentkit.core.AgentDefinition;
import io.github.springagentkit.core.AgentEngine;
import io.github.springagentkit.core.AgentInfo;
import io.github.springagentkit.core.AgentMessage;
import io.github.springagentkit.core.AgentRun;
import io.github.springagentkit.core.AgentService;
import io.github.springagentkit.core.AgentTools;
import io.github.springagentkit.core.ModelInfo;
import io.github.springagentkit.core.ServiceAgentEngine;
import io.github.springagentkit.core.SkillInfo;
import io.github.springagentkit.core.SpringAiAgentEngine;
import io.github.springagentkit.core.ToolPolicy;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.part.ReasoningPart;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.metadata.ToolMetadata;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentEngineTests {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final ScriptedModel model = new ScriptedModel();
	private final OrderTools orders = new OrderTools();
	private final Collector channel = new Collector();

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
			.withConfiguration(AutoConfigurations.of(AgentKitAutoConfiguration.class))
			.withBean(ChatModel.class, () -> this.model)
			.withBean(ChatClient.Builder.class, () -> ChatClient.builder(this.model))
			.withBean(OrderTools.class, () -> this.orders);

	private ApplicationContextRunner configured() {
		return this.runner.withPropertyValues("spring-agent-kit.agents[0].id=shop",
				"spring-agent-kit.agents[0].models[0]=test", "spring-agent-kit.agents[0].tools[0]=order",
				"spring-agent-kit.agents[1].id=other");
	}

	private static AgentRun request() {
		return new AgentRun("shop", "test", "alice", "one", List.of(), "Order?", List.of());
	}

	@Test
	void fallbackWithoutChatModelOrVectorStore() {
		new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(AgentKitAutoConfiguration.class))
				.withClassLoader(new FilteredClassLoader("org.springframework.ai.vectorstore"))
				.withBean(AgentService.class, () -> message -> Flux.just("custom"))
				.run(context -> {
					AgentEngine engine = context.getBean(AgentEngine.class);
					assertThat(engine).isInstanceOf(ServiceAgentEngine.class);
					engine.run(request(), this.channel);
					assertThat(this.channel.answer).isEqualTo("custom");
				});
	}

	@Test
	void defaultRequiresConfirmationAndPreservesUserIdentity() {
		configured().run(context -> {
			AgentEngine engine = context.getBean(AgentEngine.class);
			assertThat(engine).isInstanceOf(SpringAiAgentEngine.class);
			assertThat(engine.agents()).hasSize(2);
			this.model.call("order", "{\"number\":3}");
			engine.run(request(), this.channel);
			assertThat(this.channel.events).containsSubsequence("permission", "tool", "tool", "delta", "final");
			assertThat(this.orders.calls.get()).isEqualTo(1);
			assertThat(this.channel.answer).isEqualTo("done");
			List<Message> messages = this.model.prompts.get(1).getInstructions();
			assertThat(messages.get(messages.size() - 1)).isInstanceOfSatisfying(ToolResponseMessage.class,
					result -> assertThat(result.getResponses().get(0).responseData()).contains("alice:3"));
			assertThatThrownBy(() -> engine.run(new AgentRun("shop", "forbidden", "alice", "one",
					List.of(), "x", List.of()), this.channel)).isInstanceOf(IllegalArgumentException.class);
		});
	}

	@Test
	void denialRemovesToolAndBlocksRepeatedRequests() {
		configured().run(context -> {
			this.channel.allow = false;
			this.model.call("order", "{\"number\":3}");
			this.model.call("order", "{\"number\":3}");
			context.getBean(AgentEngine.class).run(request(), this.channel);
			assertThat(this.orders.calls.get()).isZero();
			assertThat(this.channel.events).containsOnlyOnce("permission");
			assertThat(this.model.names(1)).doesNotContain("order");
			assertThat(this.channel.toolEvents).hasSize(2);
			assertThat(this.channel.toolEvents).allSatisfy(event -> assertThat(event)
					.containsEntry("status", "denied")
					.containsEntry("arguments", "{\"number\":3}"));
			assertThat(this.channel.toolEvents.get(0)).containsEntry("result", "Denied. Do not retry.");
			assertThat(this.channel.toolEvents.get(1)).containsEntry("result", "Not available. Do not retry.");
		});
	}

	@Test
	void toolEventsIncludeArgumentsAndTerminalResults() {
		configured().run(context -> {
			this.model.call("order", "{\"number\":3}");
			context.getBean(AgentEngine.class).run(request(), this.channel);
			assertThat(this.channel.toolEvents).hasSize(2);
			assertThat(this.channel.toolEvents.get(0))
					.containsEntry("id", "id0")
					.containsEntry("name", "order")
					.containsEntry("status", "running")
					.containsEntry("arguments", "{\"number\":3}")
					.doesNotContainKey("result");
			assertThat(this.channel.toolEvents.get(1))
					.containsEntry("id", "id0")
					.containsEntry("name", "order")
					.containsEntry("status", "succeeded")
					.containsEntry("arguments", "{\"number\":3}");
			assertThat((String) this.channel.toolEvents.get(1).get("result")).contains("alice:3").isNotBlank();
		});
	}

	@Test
	void exposedToolSchemasRequireGeneratedDescription() throws Exception {
		configured().run(context -> {
			this.model.call("order", "{\"number\":3}");
			context.getBean(AgentEngine.class).run(request(), this.channel);
			var callbacks = ((ToolCallingChatOptions) this.model.prompts.get(0).getOptions()).getToolCallbacks();
			var order = callback(callbacks, "order");
			var todo = callback(callbacks, "todo_write");
			var orderSchema = JSON.readTree(order.getToolDefinition().inputSchema());
			var todoSchema = JSON.readTree(todo.getToolDefinition().inputSchema());
			assertDescriptionProperty(orderSchema);
			assertDescriptionProperty(todoSchema);
			assertThat(orderSchema.get("properties").has("number")).isTrue();
			assertThat(todoSchema.get("properties").has("text")).isTrue();
			assertThat(orderSchema.has("additionalProperties")).isTrue();
			assertThat(order.getToolDefinition().description()).isEqualTo("Read an order");
			assertThat(todo.getToolDefinition().description()).isEqualTo(
					"Show or update the user-visible plan as a Markdown checklist with task statuses.");
			assertThat(this.model.prompts.get(0).getSystemMessage().getText()).contains("`__description` argument");
		});
	}

	@Test
	void descriptionIsStrippedFromInvocationPermissionAndEvents() {
		configured().run(context -> {
			this.model.call("order", "{\"number\":3,\"__description\":\"查询订单 3\"}");
			context.getBean(AgentEngine.class).run(request(), this.channel);
			assertThat(this.orders.calls.get()).isOne();
			assertThat(this.channel.interactions).hasSize(1);
			assertThat(this.channel.interactions.get(0))
					.containsEntry("name", "order")
					.containsEntry("description", "查询订单 3")
					.containsEntry("arguments", "{\"number\":3}");
			assertThat(this.channel.toolEvents).hasSize(2).allSatisfy(event -> assertThat(event)
					.containsEntry("description", "查询订单 3")
					.containsEntry("arguments", "{\"number\":3}"));
			var messages = this.model.prompts.get(1).getInstructions();
			assertThat(messages.get(messages.size() - 1)).isInstanceOfSatisfying(ToolResponseMessage.class,
					result -> assertThat(result.getResponses().get(0).responseData()).contains("alice:3"));
		});
	}

	@Test
	void policyReceivesCleanArgumentsWithoutGeneratedDescription() {
		var seen = new AtomicReference<String>();
		configured().withBean(ToolPolicy.class, () -> (run, name, arguments) -> {
			seen.set(arguments);
			return ToolPolicy.Decision.ALLOW;
		}).run(context -> {
			this.model.call("order", "{\"__description\":\"读取订单\",\"number\":5}");
			context.getBean(AgentEngine.class).run(request(), this.channel);
			assertThat(seen.get()).isEqualTo("{\"number\":5}");
			assertThat(this.orders.calls.get()).isOne();
			assertThat(this.channel.toolEvents).allSatisfy(event -> assertThat(event)
					.containsEntry("description", "读取订单")
					.containsEntry("arguments", "{\"number\":5}"));
		});
	}

	@Test
	void absentBlankAndInvalidDescriptionsFallBackGracefully() {
		configured().run(context -> {
			String longDescription = "说".repeat(250);
			this.model.call("order", "{\"number\":1}");
			this.model.call("order", "{\"number\":2,\"__description\":\"   \"}");
			this.model.call("order", "{\"number\":3,\"__description\":123}");
			this.model.call("order", "{\"number\":4,\"__description\":\"" + longDescription + "\"}");
			context.getBean(AgentEngine.class).run(request(), this.channel);
			assertThat(this.orders.calls.get()).isEqualTo(4);
			assertThat(this.channel.toolEvents).hasSize(8);
			for (int i = 0; i < 4; i++) {
				String id = "id" + i;
				int number = i + 1;
				var events = this.channel.toolEvents.stream().filter(event -> id.equals(event.get("id"))).toList();
				assertThat(events).hasSize(2).allSatisfy(event -> assertThat(event)
						.containsEntry("arguments", "{\"number\":" + number + "}"));
				if (i < 3) {
					assertThat(events).allSatisfy(event -> assertThat(event).doesNotContainKey("description"));
				}
				else {
					assertThat(events).allSatisfy(event -> assertThat(event)
							.containsEntry("description", "说".repeat(200)));
				}
			}
		});
	}

	@Test
	void preservesExistingDescriptionPropertyAndToolMetadata() throws Exception {
		String schema = "{\"type\":\"object\",\"properties\":{\"description\":{\"type\":\"string\","
				+ "\"description\":\"Existing\"},\"id\":{\"type\":\"integer\"}},\"required\":[\"description\"],"
				+ "\"additionalProperties\":false}";
		String arguments = "{\"description\":\"显示已有说明\",\"id\":7,\"__description\":\"整理已有订单\"}";
		String cleaned = "{\"description\":\"显示已有说明\",\"id\":7}";
		var tool = new SimpleTool("existing", "Existing tool", schema, true, true);
		var agent = AgentDefinition.of("test", "Test", "Help.", List.of("existing"));
		this.model.call("existing", arguments);
		try (var engine = new SpringAiAgentEngine(this.model, List.of(agent), Map.of("existing", tool), Map.of(), null)) {
			engine.run(new AgentRun("test", null, "alice", "s1", List.of(), "hi", List.of()), this.channel);
			var callbacks = ((ToolCallingChatOptions) this.model.prompts.get(0).getOptions()).getToolCallbacks();
			var exposed = callback(callbacks, "existing");
			var original = JSON.readTree(schema);
			var exposedSchema = JSON.readTree(exposed.getToolDefinition().inputSchema());
			assertDescriptionProperty(exposedSchema);
			assertThat(exposedSchema.get("properties").get("description"))
					.isEqualTo(original.get("properties").get("description"));
			assertThat(exposedSchema.get("additionalProperties")).isEqualTo(original.get("additionalProperties"));
			assertThat(exposed.getToolMetadata().requiresConfirmation()).isTrue();
			assertThat(exposed.getToolMetadata().returnDirect()).isTrue();
			assertThat(tool.arguments).containsExactly(cleaned);
			assertThat(this.channel.interactions).hasSize(1);
			assertThat(this.channel.interactions.get(0))
					.containsEntry("name", "existing")
					.containsEntry("description", "整理已有订单")
					.containsEntry("arguments", cleaned);
			assertThat(this.channel.toolEvents).allSatisfy(event -> assertThat(event)
					.containsEntry("description", "整理已有订单")
					.containsEntry("arguments", cleaned));
		}
	}

	@Test
	void reservedDescriptionPropertyCollisionRemainsUntouchedAndFallsBackToToolName() throws Exception {
		String schema = "{\"type\":\"object\",\"properties\":{\"__description\":{\"type\":\"string\","
				+ "\"description\":\"Existing reserved property\"},\"id\":{\"type\":\"integer\"}},"
				+ "\"required\":[\"__description\"],\"additionalProperties\":false}";
		String arguments = "{\"__description\":\"调用方自带值\",\"id\":9}";
		var tool = new SimpleTool("reserved", "Reserved tool", schema, true, true);
		var agent = AgentDefinition.of("test", "Test", "Help.", List.of("reserved"));
		this.model.call("reserved", arguments);
		try (var engine = new SpringAiAgentEngine(this.model, List.of(agent), Map.of("reserved", tool), Map.of(), null)) {
			engine.run(new AgentRun("test", null, "alice", "s1", List.of(), "hi", List.of()), this.channel);
			var callbacks = ((ToolCallingChatOptions) this.model.prompts.get(0).getOptions()).getToolCallbacks();
			var exposed = callback(callbacks, "reserved");
			assertThat(exposed.getToolDefinition().inputSchema()).isEqualTo(schema);
			assertThat(exposed.getToolMetadata().requiresConfirmation()).isTrue();
			assertThat(exposed.getToolMetadata().returnDirect()).isTrue();
			assertThat(tool.arguments).containsExactly(arguments);
			assertThat(this.channel.interactions).hasSize(1);
			assertThat(this.channel.interactions.get(0))
					.containsEntry("name", "reserved")
					.containsEntry("arguments", arguments)
					.doesNotContainKey("description");
			assertThat(this.channel.toolEvents).allSatisfy(event -> assertThat(event)
					.containsEntry("arguments", arguments)
					.doesNotContainKey("description"));
		}
	}

	@Test
	void malformedMissingAndNonObjectSchemasFallBackToOriginalDefinitions() {
		var malformed = new SimpleTool("malformed", "Malformed", "not-json", false, false);
		var nonObject = new SimpleTool("non_object", "Array schema", "[]", false, false);
		var missing = new SimpleTool("missing_schema", "Missing schema", null, false, false);
		var agent = AgentDefinition.of("test", "Test", "Help.",
				List.of("malformed", "non_object", "missing_schema"));
		Map<String, ToolCallback> tools = Map.of("malformed", malformed, "non_object", nonObject, "missing_schema",
				missing);
		this.model.call("malformed", "{\"x\":1}");
		this.model.call("non_object", "{\"y\":2,\"description\":\"business\",\"__description\":\"reserved\"}");
		this.model.call("missing_schema", "{\"z\":3}");
		try (var engine = new SpringAiAgentEngine(this.model, List.of(agent), tools, Map.of(), null)) {
			engine.run(new AgentRun("test", null, "alice", "s1", List.of(), "hi", List.of()), this.channel);
			var callbacks = ((ToolCallingChatOptions) this.model.prompts.get(0).getOptions()).getToolCallbacks();
			assertThat(callback(callbacks, "malformed").getToolDefinition().inputSchema()).isEqualTo("not-json");
			assertThat(callback(callbacks, "non_object").getToolDefinition().inputSchema()).isEqualTo("[]");
			assertThat(callback(callbacks, "missing_schema").getToolDefinition().inputSchema()).isNull();
			assertThat(malformed.arguments).containsExactly("{\"x\":1}");
			assertThat(nonObject.arguments)
					.containsExactly("{\"y\":2,\"description\":\"business\",\"__description\":\"reserved\"}");
			assertThat(missing.arguments).containsExactly("{\"z\":3}");
			assertThat(this.channel.toolEvents).allSatisfy(event -> assertThat(event).doesNotContainKey("description"));
		}
	}

	private static void assertDescriptionProperty(tools.jackson.databind.JsonNode schema) {
		assertThat(schema.get("type").asString()).isEqualTo("object");
		var properties = schema.get("properties");
		assertThat(properties).isNotNull();
		var description = properties.get("__description");
		assertThat(description).isNotNull();
		assertThat(description.get("type").asString()).isEqualTo("string");
		assertThat(description.get("description").asString()).isNotBlank();
		var required = schema.get("required");
		assertThat(required.isArray()).isTrue();
		List<String> names = new ArrayList<>();
		for (var item : required) {
			names.add(item.asString());
		}
		assertThat(names).contains("__description");
	}

	private static ToolCallback callback(List<ToolCallback> callbacks, String name) {
		return callbacks.stream().filter(item -> item.getToolDefinition().name().equals(name)).findFirst().orElseThrow();
	}

	@Test
	void failedAndTimeoutToolEventsIncludeFailureMessages() {
		configured().run(context -> {
			this.model.call("order", "[]");
			context.getBean(AgentEngine.class).run(request(), this.channel);
			assertThat(this.channel.toolEvents).hasSize(1);
			assertThat(this.channel.toolEvents.get(0))
					.containsEntry("status", "failed")
					.containsEntry("arguments", "[]")
					.containsEntry("result", "Expected a JSON object of at most 65536 characters.");
		});
		this.channel.toolEvents.clear();
		this.model.calls.clear();
		configured().run(context -> {
			this.model.call("order", "{\"number\":-2}");
			context.getBean(AgentEngine.class).run(request(), this.channel);
			assertThat(this.channel.toolEvents).hasSize(2);
			assertThat(this.channel.toolEvents.get(0)).containsEntry("status", "running")
					.containsEntry("arguments", "{\"number\":-2}");
			assertThat(this.channel.toolEvents.get(1))
					.containsEntry("status", "failed")
					.containsEntry("arguments", "{\"number\":-2}")
					.containsEntry("result", "Tool failed. Do not retry.");
		});
		this.channel.toolEvents.clear();
		this.model.calls.clear();
		configured().withPropertyValues("spring-agent-kit.agents[0].tool-timeout-seconds=1").run(context -> {
			this.model.call("order", "{\"number\":-1}");
			context.getBean(AgentEngine.class).run(request(), this.channel);
			assertThat(this.channel.toolEvents).hasSize(2);
			assertThat(this.channel.toolEvents.get(0)).containsEntry("status", "running")
					.containsEntry("arguments", "{\"number\":-1}");
			assertThat(this.channel.toolEvents.get(1))
					.containsEntry("status", "timeout")
					.containsEntry("arguments", "{\"number\":-1}")
					.containsEntry("result", "Timed out. Outcome unknown. Do not retry.");
		});
	}

	@Test
	void backgroundToolResultReturnsToModel() {
		configured().withPropertyValues("spring-agent-kit.agents[0].background-tools[0]=order").run(context -> {
			this.model.call("order", "{\"number\":4}");
			context.getBean(AgentEngine.class).run(request(), this.channel);
			assertThat(this.channel.events).containsSubsequence("task", "task", "final");
			assertThat(this.model.prompts).anyMatch(prompt -> prompt.getContents().contains("alice:4"));
		});
	}

	@Test
	void builtInInteractionsAndDelegate() {
		configured().withPropertyValues("spring-agent-kit.agents[0].delegates[0]=other").run(context -> {
			this.model.call("todo_write", "{\"text\":\"- [ ] review\"}");
			this.model.call("ask_question", """
					{"questions":[{"header":"Choice","question":"What?","multiple":true,
					"options":[{"label":"A","description":"first"},{"label":"B"}]}]}
					""");
			this.model.call("spawn_agent", "{\"agentId\":\"other\",\"task\":\"review\"}");
			context.getBean(AgentEngine.class).run(request(), this.channel);
			assertThat(this.channel.events).containsSubsequence("plan", "question", "final");
			assertThat(this.channel.interactions).hasSize(1);
			@SuppressWarnings("unchecked")
			var questions = (List<Map<String, Object>>) this.channel.interactions.get(0).get("questions");
			assertThat(questions).hasSize(1);
			assertThat(questions.get(0)).containsEntry("header", "Choice").containsEntry("question", "What?")
				.containsEntry("multiple", true).containsEntry("custom", true);
			@SuppressWarnings("unchecked")
			var options = (List<Map<String, String>>) questions.get(0).get("options");
			assertThat(options).containsExactly(Map.of("label", "A", "description", "first"),
					Map.of("label", "B", "description", ""));
			assertThat(this.model.prompts.get(3).getUserMessage().getText()).isEqualTo("review");
			assertThat(this.model.names(3)).doesNotContain("spawn_agent", "order");
		});
	}

	@Test
	void askQuestionExposesStructuredSchemaAndValidatesInput() throws Exception {
		configured().run(context -> {
			context.getBean(AgentEngine.class).run(request(), this.channel);
			var callbacks = ((ToolCallingChatOptions) this.model.prompts.get(0).getOptions()).getToolCallbacks();
			var question = callback(callbacks, "ask_question");
			String schemaText = question.getToolDefinition().inputSchema();
			var schema = JSON.readTree(schemaText);
			assertDescriptionProperty(schema);
			assertThat(question.getToolDefinition().description())
				.contains("JSON array", "legacy");
			assertThat(schema.get("properties").get("questions").get("type").asString()).isEqualTo("array");
			assertThat(schemaText).contains("\"questions\"", "\"header\"", "\"question\"", "\"options\"",
					"\"label\"", "\"description\"", "\"multiple\"");
		});
		List<String> invalid = new ArrayList<>();
		invalid.add("{\"questions\":[]}");
		invalid.add("{}");
		invalid.add("{\"questions\":[{\"question\":\"   \"}]}");
		invalid.add("{\"questions\":[{\"question\":\"Q\",\"options\":[{\"label\":\" \"}]}]}");
		List<Map<String, Object>> nine = new ArrayList<>();
		for (int i = 0; i < 9; i++) {
			nine.add(Map.of("question", "Q" + i));
		}
		invalid.add(JSON.writeValueAsString(Map.of("questions", nine)));
		List<Map<String, Object>> manyOptions = new ArrayList<>();
		for (int i = 0; i < 17; i++) {
			manyOptions.add(Map.of("label", "O" + i));
		}
		invalid.add(JSON.writeValueAsString(Map.of("questions",
				List.of(Map.of("question", "Q", "options", manyOptions)))));
		for (String arguments : invalid) {
			this.model.calls.clear();
			this.model.prompts.clear();
			this.channel.toolEvents.clear();
			this.channel.interactions.clear();
			this.channel.events.clear();
			this.model.call("ask_question", arguments);
			configured().run(context -> context.getBean(AgentEngine.class).run(request(), this.channel));
			assertThat(this.channel.events).doesNotContain("question");
			assertThat(this.channel.toolEvents).anySatisfy(event -> assertThat(event)
				.containsEntry("name", "ask_question").containsEntry("status", "failed")
				.containsEntry("result", "Tool failed. Do not retry."));
		}
		this.model.calls.clear();
		this.model.prompts.clear();
		this.channel.toolEvents.clear();
		this.channel.interactions.clear();
		this.channel.events.clear();
		this.channel.interactionAnswer = "[\"First\",\"Second\"]";
		this.model.call("ask_question",
				"{\"questions\":[{\"question\":\"Q1\"},{\"header\":\"H2\",\"question\":\"Q2\",\"options\":[]}]}");
		configured().run(context -> {
			context.getBean(AgentEngine.class).run(request(), this.channel);
			assertThat(this.channel.toolEvents).anySatisfy(event -> assertThat(event)
				.containsEntry("name", "ask_question").containsEntry("status", "succeeded")
				.containsEntry("result", "[\"First\",\"Second\"]"));
			var messages = this.model.prompts.get(1).getInstructions();
			assertThat(messages.get(messages.size() - 1)).isInstanceOfSatisfying(ToolResponseMessage.class,
					result -> assertThat(result.getResponses().get(0).responseData()).isEqualTo("[\"First\",\"Second\"]"));
		});
		this.channel.interactionAnswer = null;
	}

	@Test
	void preservesPrefixAcrossFiveTurnsWithoutExposingUnlistedTools() {
		this.runner.withClassLoader(new FilteredClassLoader("org.springframework.ai.vectorstore")).run(context -> {
			AgentEngine engine = context.getBean(AgentEngine.class);
			List<AgentMessage> history = new ArrayList<>();
			String prefix = "";
			for (int i = 0; i < 5; i++) {
				String question = "question " + i;
				engine.run(new AgentRun("default", null, "alice", "one", history, question, List.of()), this.channel);
				String contents = this.model.prompts.get(i).getContents();
				assertThat(contents).startsWith(prefix);
				assertThat(this.model.names(i)).doesNotContain("order");
				assertThat(this.model.names(i)).isEqualTo(this.model.names(0));
				prefix = contents;
				history.add(new AgentMessage("user", question));
				history.add(new AgentMessage("assistant", this.channel.answer));
			}
		});
	}

	@Test
	void compactsHistoryWithoutLosingLatestRequest() {
		configured().withPropertyValues("spring-agent-kit.agents[0].context-chars=4096").run(context -> {
			var history = List.of(new AgentMessage("user", "x".repeat(5000)), new AgentMessage("assistant", "recent"));
			context.getBean(AgentEngine.class).run(new AgentRun("shop", null, "alice", "one", history,
					"latest", List.of()), this.channel);
			assertThat(this.channel.events).contains("compaction");
			assertThat(this.model.prompts.get(0).getContents()).contains("recent", "latest").hasSizeLessThan(4096);
		});
	}

	@Test
	void skillsLoadOnlyEnabledInstructionsAndTextReferences() {
		configured().withPropertyValues("spring-agent-kit.agents[0].skills[0]=example").run(context -> {
			this.model.call("load_skill", "{\"name\":\"example\"}");
			this.model.call("load_skill", "{\"name\":\"example\",\"reference\":\"references/orders.md\"}");
			context.getBean(AgentEngine.class).run(request(), this.channel);
			assertThat(this.model.prompts.get(0).getContents()).contains("Test-only instructions")
					.doesNotContain("approved order workflow");
			assertThat(this.model.prompts.get(1).getInstructions().toString()).contains("approved order workflow");
			assertThat(this.model.prompts.get(2).getInstructions().toString()).contains("Check ownership");
		});
	}

	@Test
	void exposesSkillMetadataAndInjectsExplicitlySelectedSkillInstructions() {
		configured().withPropertyValues("spring-agent-kit.agents[0].skills[0]=example").run(context -> {
			AgentEngine engine = context.getBean(AgentEngine.class);
			AgentInfo shop = engine.agents().stream().filter(agent -> agent.id().equals("shop")).findFirst()
					.orElseThrow();
			assertThat(shop.skills()).containsExactly(
					new SkillInfo("example", "Test-only instructions for order support"));

			engine.run(new AgentRun("shop", "test", "alice", "one", List.of(), "help", List.of(), "none",
					"example"), this.channel);
			var prompt = this.model.prompts.get(0);
			assertThat(prompt.getUserMessage().getText())
					.contains("The user explicitly selected the skill \"example\". Follow its instructions below."
							+ " Use load_skill only if you need its references or templates.")
					.contains("<<<SKILL_INSTRUCTIONS_START: example>>>", "name: example",
							"description: Test-only instructions for order support",
							"Use the approved order workflow listed in references/orders.md.",
							"<<<SKILL_INSTRUCTIONS_END: example>>>")
					.doesNotContain("Check ownership");
			assertThat(prompt.getSystemMessage().getText()).contains("Test-only instructions for order support")
					.doesNotContain("approved order workflow");

			engine.run(new AgentRun("shop", "test", "alice", "one", List.of(), "plain", List.of()),
					this.channel);
			assertThat(this.model.prompts.get(1).getUserMessage().getText())
					.doesNotContain("<<<SKILL_INSTRUCTIONS_START", "approved order workflow");

			assertThatThrownBy(() -> engine.run(new AgentRun("shop", "test", "alice", "one", List.of(), "bad",
					List.of(), "none", "other"), this.channel)).isInstanceOf(IllegalStateException.class)
					.hasMessageContaining("Skill");
		});
	}

	@Test
	void privateKnowledgeRejectsDocumentsReturnedByNonFilteringStores() {
		var store = mock(VectorStore.class);
		when(store.similaritySearch(any(SearchRequest.class))).thenReturn(List.of(
				new Document("private", Map.of("userId", "bob")), new Document("mine", Map.of("userId", "alice")),
				new Document("missing")));
		this.runner.withBean(VectorStore.class, () -> store)
				.withPropertyValues("spring-agent-kit.agents[0].id=shop", "spring-agent-kit.agents[0].models[0]=test",
						"spring-agent-kit.agents[0].tools[0]=knowledge_search")
				.run(context -> {
					this.model.call("knowledge_search", "{\"query\":\"sales\"}");
					context.getBean(AgentEngine.class).run(request(), this.channel);
					var messages = this.model.prompts.get(1).getInstructions();
					var result = (ToolResponseMessage) messages.get(messages.size() - 1);
					assertThat(result.getResponses().get(0).responseData()).contains("mine").doesNotContain("private", "missing");
				});
	}

	@Test
	void invalidArgumentsCannotReachConfirmationOrBusinessCode() {
		configured().run(context -> {
			this.model.call("order", "{\"number\":1,\"number\":2}");
			this.model.call("order", "{\"number\":1}{}");
			this.model.call("order", "[]");
			context.getBean(AgentEngine.class).run(request(), this.channel);
			assertThat(this.orders.calls.get()).isZero();
			assertThat(this.channel.events).doesNotContain("permission");
		});
	}

	@Test
	void lastStepDoesNotStartAnUnreviewableBusinessOperation() {
		configured().withPropertyValues("spring-agent-kit.agents[0].max-steps=1").run(context -> {
			this.model.call("order", "{\"number\":3}");
			var engine = context.getBean(AgentEngine.class);
			assertThatThrownBy(() -> engine.run(request(), this.channel)).isInstanceOf(IllegalStateException.class);
			assertThat(this.orders.calls.get()).isZero();
		});
	}

	@Test
	void timeoutInterruptsWorkerAndPreventsDuplicateExecution() {
		configured().withPropertyValues("spring-agent-kit.agents[0].tool-timeout-seconds=1").run(context -> {
			this.model.call("order", "{\"number\":-1}");
			this.model.call("order", "{\"number\":-1}");
			context.getBean(AgentEngine.class).run(request(), this.channel);
			assertThat(this.orders.stopped.await(2, TimeUnit.SECONDS)).isTrue();
			assertThat(this.orders.calls.get()).isOne();
			assertThat(this.model.names(1)).doesNotContain("order");
		});
	}

	@Test
	void exposesConfiguredModelMetadataAndDefaultModel() {
		configured().withPropertyValues("spring-agent-kit.models.test.reasoning-levels[0]=none",
				"spring-agent-kit.models.test.reasoning-levels[1]=high", "spring-agent-kit.models.test.context-length=128000",
				"spring-agent-kit.models.test.output-length=16000", "spring-agent-kit.models.test.vision=true")
				.run(context -> {
					AgentInfo shop = context.getBean(AgentEngine.class).agents().stream()
							.filter(agent -> agent.id().equals("shop")).findFirst().orElseThrow();
					assertThat(shop.defaultModel()).isEqualTo("test");
					assertThat(shop.models()).containsExactly("test");
					ModelInfo info = shop.modelMetadata().get("test");
					assertThat(info).isEqualTo(new ModelInfo("test", List.of("none", "high"), 128000, 16000, true));
				});
	}

	@Test
	void defaultAgentUsesChatModelDefaultModelAndMetadata() {
		this.model.chatOptions = ToolCallingChatOptions.builder().model("host-default").build();
		this.runner.withClassLoader(new FilteredClassLoader("org.springframework.ai.vectorstore"))
				.withPropertyValues("spring-agent-kit.models.host-default.context-length=64000",
						"spring-agent-kit.models.host-default.output-length=4000")
				.run(context -> {
					AgentEngine engine = context.getBean(AgentEngine.class);
					AgentInfo agent = engine.agents().stream().filter(item -> item.id().equals("default")).findFirst()
							.orElseThrow();
					assertThat(agent.models()).isEmpty();
					assertThat(agent.defaultModel()).isEqualTo("host-default");
					assertThat(agent.modelMetadata()).containsKey("host-default");
					assertThat(agent.modelMetadata().get("host-default").contextLength()).isEqualTo(64000);
				});
	}

	@Test
	void agentWithoutModelsAcceptsConfiguredDefaultModelAndRejectsUnknown() {
		this.model.chatOptions = ToolCallingChatOptions.builder().model("host-default").build();
		this.runner.run(context -> {
			AgentEngine engine = context.getBean(AgentEngine.class);
			engine.run(new AgentRun("default", "host-default", "alice", "one", List.of(), "hi", List.of()),
					this.channel);
			assertThat(this.channel.answer).isEqualTo("done");
			assertThat(this.channel.events).contains("final");
			assertThat(((ToolCallingChatOptions) this.model.prompts.get(0).getOptions()).getModel())
					.isEqualTo("host-default");
			assertThatThrownBy(() -> engine.run(new AgentRun("default", "other", "alice", "one", List.of(), "hi",
					List.of()), this.channel)).isInstanceOf(IllegalArgumentException.class);
		});
		this.model.chatOptions = null;
		this.runner.run(context -> {
			AgentEngine engine = context.getBean(AgentEngine.class);
			assertThatThrownBy(() -> engine.run(new AgentRun("default", "host-default", "alice", "one", List.of(), "hi",
					List.of()), this.channel)).isInstanceOf(IllegalArgumentException.class);
		});
	}

	@Test
	void formatsTextAndPdfNamedAttachmentsAsExplicitExtractedContent() {
		this.runner.run(context -> {
			AgentEngine engine = context.getBean(AgentEngine.class);
			var text = new AgentAttachment("notes.txt", "text/plain",
					"hello file".getBytes(StandardCharsets.UTF_8));
			var pdf = new AgentAttachment("未命名1_加水印.pdf", "text/plain",
					"这是一个简单的 demo".getBytes(StandardCharsets.UTF_8));
			var binary = new AgentAttachment("data.bin", "application/octet-stream", new byte[] { 1, 2, 3 });
			engine.run(new AgentRun("default", null, "alice", "one", List.of(), "Summarize",
					List.of(text, pdf, binary)), this.channel);
			String prompt = this.model.prompts.get(0).getUserMessage().getText();
			assertThat(prompt)
					.contains("The user attached a file named \"notes.txt\". Its full extracted text is included below;"
							+ " use this text directly to answer — no file-reading or PDF tool is available or needed.")
					.contains("<<<ATTACHMENT_TEXT_START: notes.txt>>>\nhello file\n<<<ATTACHMENT_TEXT_END: notes.txt>>>")
					.contains("The user attached a file named \"未命名1_加水印.pdf\". This PDF has already been converted"
							+ " to text.")
					.contains("<<<ATTACHMENT_TEXT_START: 未命名1_加水印.pdf>>>\n这是一个简单的 demo\n"
							+ "<<<ATTACHMENT_TEXT_END: 未命名1_加水印.pdf>>>")
					.contains("The user attached a file named \"data.bin\". Its contents were not extracted into the"
							+ " prompt");
		});
	}

	@Test
	void appliesOutputLengthAndReasoningEffortToOptions() {
		configured().withPropertyValues("spring-agent-kit.models.test.reasoning-levels[0]=none",
				"spring-agent-kit.models.test.reasoning-levels[1]=high",
				"spring-agent-kit.models.test.output-length=12345").run(context -> {
					this.model.chatOptions = OpenAiChatOptions.builder().model("test").build();
					AgentEngine engine = context.getBean(AgentEngine.class);
					engine.run(new AgentRun("shop", "test", "alice", "one", List.of(), "hi", List.of(), "high"),
							this.channel);
					OpenAiChatOptions options = (OpenAiChatOptions) this.model.prompts.get(0).getOptions();
					assertThat(options.getModel()).isEqualTo("test");
					assertThat(options.getMaxTokens()).isEqualTo(12345);
					assertThat(options.getReasoningEffort()).isEqualTo("high");
					assertThat(options.getReplayReasoningContent()).isTrue();

					engine.run(new AgentRun("shop", "test", "alice", "one", List.of(), "hi", List.of()), this.channel);
					OpenAiChatOptions plain = (OpenAiChatOptions) this.model.prompts.get(1).getOptions();
					assertThat(plain.getReasoningEffort()).isNull();
					assertThat(plain.getReplayReasoningContent()).isFalse();
				});
	}

	@Test
	void rejectsReasoningEffortWhenBuilderDoesNotSupportIt() {
		configured().run(context -> assertThatThrownBy(() -> context.getBean(AgentEngine.class)
				.run(new AgentRun("shop", "test", "alice", "one", List.of(), "hi", List.of(), "high"), this.channel))
				.isInstanceOf(IllegalStateException.class));
	}

	@Test
	void emitsReasoningEventsOnlyForMainRun() {
		configured().run(context -> {
			this.model.reasoning = List.of(ReasoningPart.of("thinking"), ReasoningPart.of(" more"));
			context.getBean(AgentEngine.class).run(request(), this.channel);
			assertThat(this.channel.reasoning).isEqualTo("thinking more");
			assertThat(this.channel.events).contains("reasoning", "delta", "final");
		});
	}

	@AgentTools
	static class OrderTools {
		final AtomicInteger calls = new AtomicInteger();
		final CountDownLatch stopped = new CountDownLatch(1);

		@Tool(description = "Read an order")
		public String order(int number, ToolContext context) throws InterruptedException {
			this.calls.incrementAndGet();
			if (number == -2) {
				throw new IllegalStateException("demo failure");
			}
			if (number < 0) {
				try {
					new CountDownLatch(1).await(10, TimeUnit.SECONDS);
				}
				finally {
					this.stopped.countDown();
				}
			}
			return context.getContext().get("userId") + ":" + number;
		}
	}

	record TestDefinition(String name, String description, String inputSchema) implements ToolDefinition {
	}

	static class SimpleTool implements ToolCallback {
		final ToolDefinition definition;
		final ToolMetadata metadata;
		final List<String> arguments = new CopyOnWriteArrayList<>();

		SimpleTool(String name, String description, String schema, boolean requiresConfirmation, boolean returnDirect) {
			this.definition = new TestDefinition(name, description, schema);
			this.metadata = ToolMetadata.builder().requiresConfirmation(requiresConfirmation)
				.returnDirect(returnDirect).build();
		}

		@Override
		public ToolDefinition getToolDefinition() {
			return this.definition;
		}

		@Override
		public ToolMetadata getToolMetadata() {
			return this.metadata;
		}

		@Override
		public String call(String arguments) {
			this.arguments.add(arguments);
			return "ok";
		}

		@Override
		public String call(String arguments, ToolContext context) {
			return call(arguments);
		}
	}

	static class ScriptedModel implements ChatModel {
		final List<Prompt> prompts = new ArrayList<>();
		final List<AssistantMessage> calls = new ArrayList<>();
		ChatOptions chatOptions;
		List<ReasoningPart> reasoning = List.of();

		void call(String name, String args) {
			var call = new AssistantMessage.ToolCall("id" + this.calls.size(), "function", name, args);
			this.calls.add(AssistantMessage.builder().toolCalls(List.of(call)).build());
		}

		List<String> names(int index) {
			var options = (ToolCallingChatOptions) this.prompts.get(index).getOptions();
			return options.getToolCallbacks().stream().map(tool -> tool.getToolDefinition().name()).toList();
		}

		@Override
		public ChatOptions getOptions() {
			return this.chatOptions == null ? ChatModel.super.getOptions() : this.chatOptions;
		}

		@Override
		public ChatResponse call(Prompt prompt) {
			throw new UnsupportedOperationException();
		}

		@Override
		public Flux<ChatResponse> stream(Prompt prompt) {
			this.prompts.add(prompt);
			AssistantMessage output = this.calls.isEmpty() ? new AssistantMessage("done") : this.calls.remove(0);
			if (!this.reasoning.isEmpty()) {
				output = AssistantMessage.builder().content(output.getText()).reasoning(this.reasoning)
						.toolCalls(output.getToolCalls()).build();
			}
			return Flux.just(new ChatResponse(List.of(new Generation(output))));
		}
	}

	static class Collector implements AgentChannel {
		final List<String> events = new ArrayList<>();
		final List<Map<String, Object>> toolEvents = new ArrayList<>();
		final List<Map<String, Object>> interactions = new ArrayList<>();
		boolean allow = true;
		String answer;
		String interactionAnswer;
		String reasoning = "";

		@Override
		public void emit(String type, Map<String, Object> data) {
			this.events.add(type);
			if ("final".equals(type)) {
				this.answer = (String) data.get("text");
			}
			if ("reasoning".equals(type)) {
				this.reasoning += data.get("text");
			}
			if ("tool".equals(type)) {
				this.toolEvents.add(data);
			}
		}

		@Override
		public String ask(String type, Map<String, Object> data) {
			this.events.add(type);
			this.interactions.add(data);
			if ("question".equals(type) && this.interactionAnswer != null) {
				return this.interactionAnswer;
			}
			return this.allow ? "allow" : "deny";
		}

		@Override
		public boolean cancelled() {
			return false;
		}
	}

}
