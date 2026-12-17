package io.github.springagentkit.ui;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import io.github.springagentkit.core.AgentChannel;
import io.github.springagentkit.core.AgentEngine;
import io.github.springagentkit.core.AgentInfo;
import io.github.springagentkit.core.AgentRun;
import io.github.springagentkit.core.AgentService;
import io.github.springagentkit.core.ModelInfo;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import reactor.core.publisher.Flux;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@SpringBootTest(classes = SessionModelSelectionTest.App.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = "spring-agent-kit.storage.url=jdbc:sqlite::memory:")
@Timeout(20)
class SessionModelSelectionTest {

	static final List<AgentRun> RUNS = new CopyOnWriteArrayList<>();

	@Configuration
	@EnableAutoConfiguration
	static class App {

		@Bean
		AgentService service() {
			return Flux::just;
		}

		@Bean
		AgentEngine engine() {
			return new AgentEngine() {
				@Override
				public List<AgentInfo> agents() {
					return List.of(new AgentInfo("chat", "Chat", List.of("text", "vision"), "text",
							Map.of("text", new ModelInfo("text", List.of("none", "low", "high"), 128000, 16000, false),
									"vision", new ModelInfo("vision", List.of("none", "medium"), 128000, 8000, true))));
				}

				@Override
				public void run(AgentRun request, AgentChannel channel) {
					RUNS.add(request);
					channel.emit("delta", Map.of("text", "ok"));
					channel.emit("final", Map.of("text", "ok"));
				}
			};
		}

	}

	private final JsonMapper json = JsonMapper.builder().build();

	@LocalServerPort
	int port;

	@BeforeEach
	void resetRuns() {
		RUNS.clear();
	}

	private HttpClient client() {
		return HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
	}

	private String call(HttpClient client, String method, String path, String body, int expected) throws Exception {
		var builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/agent/api" + path))
				.timeout(Duration.ofSeconds(5));
		if (body != null) {
			builder.header("Content-Type", "application/json");
		}
		switch (method) {
			case "GET" -> builder.GET();
			case "POST" -> builder.POST(HttpRequest.BodyPublishers.ofString(body == null ? "" : body));
			case "PATCH" -> builder.method("PATCH", HttpRequest.BodyPublishers.ofString(body == null ? "" : body));
			default -> throw new IllegalArgumentException(method);
		}
		var response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
		assertThat(response.statusCode()).as(response.body()).isEqualTo(expected);
		return response.body();
	}

	private JsonNode createSession(HttpClient client, String body) throws Exception {
		return this.json.readTree(call(client, "POST", "/sessions", body, 200));
	}

	private JsonNode session(HttpClient client, String id) throws Exception {
		return this.json.readTree(call(client, "GET", "/sessions/" + id, null, 200));
	}

	private void awaitDone(HttpClient client, String id, String text) {
		await().untilAsserted(() -> assertThat(call(client, "GET", "/sessions/" + id + "/export", null, 200))
				.contains(text));
	}

	@Test
	void validatesReasoningAndInheritsSavedPreference() throws Exception {
		HttpClient client = client();
		assertThat(call(client, "GET", "/preferences", null, 200)).contains("\"reasoningLevel\":\"none\"");
		assertThat(call(client, "POST", "/sessions", "{\"title\":\"x\",\"agentId\":\"chat\",\"model\":\"text\",\"reasoningLevel\":\"bogus\"}", 400))
				.isNotNull();
		assertThat(call(client, "POST", "/sessions", "{\"title\":\"x\",\"agentId\":\"chat\",\"model\":\"text\",\"reasoningLevel\":\"medium\"}", 400))
				.isNotNull();
		assertThat(call(client, "POST", "/sessions", "{\"title\":\"x\",\"agentId\":\"chat\",\"model\":\"unknown\"}", 400))
				.isNotNull();

		JsonNode first = createSession(client, "{\"title\":\"x\",\"agentId\":\"chat\",\"model\":\"text\",\"reasoningLevel\":\"high\"}");
		assertThat(first.get("model").asString()).isEqualTo("text");
		assertThat(first.get("reasoningLevel").asString()).isEqualTo("high");
		assertThat(call(client, "GET", "/preferences", null, 200)).contains("\"reasoningLevel\":\"high\"");

		JsonNode second = createSession(client, "{\"title\":\"y\",\"agentId\":\"chat\"}");
		assertThat(second.get("model").asString()).isEqualTo("text");
		assertThat(second.get("reasoningLevel").asString()).isEqualTo("high");
		String secondId = second.get("id").asString();

		JsonNode patched = this.json.readTree(call(client, "PATCH", "/sessions/" + secondId,
				"{\"reasoningLevel\":\"low\",\"pinned\":true}", 200));
		assertThat(patched.get("reasoningLevel").asString()).isEqualTo("low");
		assertThat(patched.get("pinned").asBoolean()).isTrue();
		assertThat(call(client, "GET", "/preferences", null, 200)).contains("\"reasoningLevel\":\"low\"");

		call(client, "PATCH", "/sessions/" + secondId, "{\"reasoningLevel\":\"medium\"}", 400);
		assertThat(session(client, secondId).get("reasoningLevel").asString()).isEqualTo("low");
		assertThat(call(client, "GET", "/preferences", null, 200)).contains("\"reasoningLevel\":\"low\"");

		JsonNode third = createSession(client, "{\"title\":\"z\",\"agentId\":\"chat\"}");
		assertThat(third.get("reasoningLevel").asString()).isEqualTo("low");
	}

	@Test
	void preferencesAndSessionsAreIsolatedPerUser() throws Exception {
		HttpClient alice = client();
		HttpClient bob = client();
		assertThat(call(alice, "POST", "/sessions", "{\"title\":\"a\",\"agentId\":\"chat\",\"model\":\"text\",\"reasoningLevel\":\"high\"}", 200))
				.contains("high");
		assertThat(call(alice, "GET", "/preferences", null, 200)).contains("\"reasoningLevel\":\"high\"");

		assertThat(call(bob, "GET", "/preferences", null, 200)).contains("\"reasoningLevel\":\"none\"");
		JsonNode bobSession = createSession(bob, "{\"title\":\"b\",\"agentId\":\"chat\"}");
		assertThat(bobSession.get("reasoningLevel").asString()).isEqualTo("none");
		call(bob, "PATCH", "/sessions/" + bobSession.get("id").asString(), "{\"reasoningLevel\":\"low\"}", 200);
		assertThat(call(bob, "GET", "/preferences", null, 200)).contains("\"reasoningLevel\":\"low\"");
		assertThat(call(alice, "GET", "/preferences", null, 200)).contains("\"reasoningLevel\":\"high\"");
		assertThat(call(bob, "GET", "/sessions/" + bobSession.get("id").asString(), null, 200))
				.contains("\"title\":\"b\"");
		call(alice, "GET", "/sessions/" + bobSession.get("id").asString(), null, 404);
	}

	@Test
	void imageAttachmentsRequireVisionModel() throws Exception {
		HttpClient client = client();
		String image = """
				{"name":"a.png","mimeType":"image/png","data":"aGVsbG8="}
				""";
		String textSession = createSession(client, "{\"title\":\"plain\",\"agentId\":\"chat\",\"model\":\"text\"}")
				.get("id").asString();
		call(client, "POST", "/sessions/" + textSession + "/messages",
				"{\"message\":\"look\",\"attachments\":[" + image + "]}", 400);

		JsonNode visionSession = createSession(client,
				"{\"title\":\"vision\",\"agentId\":\"chat\",\"model\":\"vision\",\"reasoningLevel\":\"medium\"}");
		String visionId = visionSession.get("id").asString();
		call(client, "POST", "/sessions/" + visionId + "/messages",
				"{\"message\":\"look\",\"attachments\":[" + image + "]}", 200);
		awaitDone(client, visionId, "look");
		assertThat(RUNS).isNotEmpty();
		assertThat(RUNS.get(RUNS.size() - 1).model()).isEqualTo("vision");
		assertThat(RUNS.get(RUNS.size() - 1).reasoningLevel()).isEqualTo("medium");
	}

	@Test
	void submitReasoningAndModelUpdateSessionAndPreference() throws Exception {
		HttpClient client = client();
		String id = createSession(client, "{\"title\":\"chat\",\"agentId\":\"chat\"}").get("id").asString();
		call(client, "POST", "/sessions/" + id + "/messages",
				"{\"message\":\"first\",\"model\":\"text\",\"reasoningLevel\":\"high\"}", 200);
		awaitDone(client, id, "first");
		assertThat(RUNS.get(0).reasoningLevel()).isEqualTo("high");
		assertThat(RUNS.get(0).model()).isEqualTo("text");
		assertThat(session(client, id).get("reasoningLevel").asString()).isEqualTo("high");
		assertThat(call(client, "GET", "/preferences", null, 200)).contains("\"reasoningLevel\":\"high\"");

		call(client, "POST", "/sessions/" + id + "/messages", "{\"message\":\"second\",\"model\":\"vision\"}", 200);
		awaitDone(client, id, "second");
		assertThat(RUNS.get(1).model()).isEqualTo("vision");
		assertThat(RUNS.get(1).reasoningLevel()).isEqualTo("none");
		assertThat(session(client, id).get("model").asString()).isEqualTo("vision");
		assertThat(session(client, id).get("reasoningLevel").asString()).isEqualTo("none");

		call(client, "POST", "/sessions/" + id + "/messages",
				"{\"message\":\"third\",\"model\":\"vision\",\"reasoningLevel\":\"low\"}", 400);
	}

}
