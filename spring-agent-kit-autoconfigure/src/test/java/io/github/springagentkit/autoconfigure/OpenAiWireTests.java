package io.github.springagentkit.autoconfigure;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import com.sun.net.httpserver.HttpServer;
import io.github.springagentkit.core.AgentDefinition;
import io.github.springagentkit.core.AgentRun;
import io.github.springagentkit.core.SpringAiAgentEngine;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;

import static org.assertj.core.api.Assertions.assertThat;

class OpenAiWireTests {

	@Test
	@Timeout(20)
	void retriesTransientFailureAndRequiresConfirmationAfterArgumentAssembly() throws Exception {
		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		var requests = new CopyOnWriteArrayList<String>();
		server.createContext("/", exchange -> {
			try (exchange) {
				requests.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
				if (requests.size() == 1) {
					exchange.getResponseHeaders().set("Retry-After", "1");
					exchange.sendResponseHeaders(503, -1);
					return;
				}
				String response = requests.size() == 2
						? chunk("""
								{"role":"assistant","content":null,"tool_calls":[{"index":0,"id":"call_a","type":"function","function":{"name":"order","arguments":"{\\\"num"}}]}
								""", null)
							+ chunk("""
								{"tool_calls":[{"index":0,"function":{"arguments":"ber\\\":42}"}}]}
								""", null)
							+ chunk("{}", "tool_calls")
						: chunk("{\"role\":\"assistant\",\"content\":\"done\"}", null) + chunk("{}", "stop");
				byte[] bytes = (response + "data: [DONE]\n\n").getBytes(StandardCharsets.UTF_8);
				exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
				exchange.sendResponseHeaders(200, bytes.length);
				exchange.getResponseBody().write(bytes);
			}
		});
		server.start();
		try {
			String endpoint = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
			var options = OpenAiChatOptions.builder().baseUrl(endpoint).apiKey("mock").maxRetries(1).model("test").build();
			var model = OpenAiChatModel.builder().options(options).build();
			var orders = new AgentEngineTests.OrderTools();
			var callback = MethodToolCallbackProvider.builder().toolObjects(orders).build().getToolCallbacks()[0];
			var agent = AgentDefinition.of("test", "Shop", "Help.", List.of("order"));
			var asked = new AtomicBoolean();
			var channel = new AgentEngineTests.Collector() {
				@Override
				public String ask(String type, Map<String, Object> data) {
					assertThat(type).isEqualTo("permission");
					assertThat(orders.calls.get()).isZero();
					assertThat(data.get("arguments")).isEqualTo("{\"number\":42}");
					asked.set(true);
					return "allow";
				}
			};
			try (var engine = new SpringAiAgentEngine(model, List.of(agent), Map.of("order", callback), Map.of(), null)) {
				engine.run(new AgentRun("test", null, "alice", "session", List.of(), "Order?", List.of()), channel);
			}
			assertThat(asked).isTrue();
			assertThat(orders.calls.get()).isOne();
			assertThat(requests).hasSize(3);
			assertThat(requests.get(2)).contains("alice:42", "call_a");
			assertThat(channel.answer).isEqualTo("done");
		}
		finally {
			server.stop(0);
		}
	}

	private static String chunk(String delta, String reason) {
		return """
				data: {"id":"mock","object":"chat.completion.chunk","created":12345,"model":"test","choices":[{"index":0,"delta":%s,"finish_reason":%s}]}

				""".formatted(delta.strip(), reason == null ? "null" : "\"" + reason + "\"");
	}

}
