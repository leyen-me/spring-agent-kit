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
import io.github.springagentkit.core.SkillInfo;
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
									"vision", new ModelInfo("vision", List.of("none", "medium"), 128000, 8000, true)),
							List.of(new SkillInfo("demo-guide", "Demo 使用指南"))));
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

	private JsonNode userEvent(HttpClient client, String id) throws Exception {
		var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/agent/api/sessions/" + id + "/events"))
				.timeout(Duration.ofSeconds(5)).build();
		try (var lines = client.send(request, HttpResponse.BodyHandlers.ofLines()).body()) {
			String line = lines.filter(item -> item.startsWith("data:") && item.contains("\"type\":\"user\""))
					.findFirst().orElseThrow();
			return this.json.readTree(line.substring(5));
		}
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
	void userEventsIncludeImageAndTextAttachmentsForReplay() throws Exception {
		HttpClient client = client();
		JsonNode session = createSession(client,
				"{\"title\":\"files\",\"agentId\":\"chat\",\"model\":\"vision\"}");
		String id = session.get("id").asString();
		call(client, "POST", "/sessions/" + id + "/messages", """
				{"message":"see files","model":"vision","attachments":[
				{"name":"a.png","mimeType":"image/png","data":"aGVsbG8="},
				{"name":"b.txt","mimeType":"text/plain","data":"dGV4dA=="}]}
				""", 200);
		awaitDone(client, id, "see files");

		JsonNode event = userEvent(client, id);
		JsonNode data = event.get("data");
		assertThat(data.get("text").asString()).isEqualTo("see files");
		assertThat(data.get("model").asString()).isEqualTo("vision");
		JsonNode attachments = data.get("attachments");
		assertThat(attachments.isArray()).isTrue();
		assertThat(attachments.size()).isEqualTo(2);
		assertThat(attachments.get(0).get("name").asString()).isEqualTo("a.png");
		assertThat(attachments.get(0).get("mimeType").asString()).isEqualTo("image/png");
		assertThat(attachments.get(0).get("data").asString()).isEqualTo("aGVsbG8=");
		assertThat(attachments.get(1).get("name").asString()).isEqualTo("b.txt");
		assertThat(attachments.get(1).get("mimeType").asString()).isEqualTo("text/plain");
		assertThat(attachments.get(1).get("data").asString()).isEqualTo("dGV4dA==");
	}

	@Test
	void exposesSkillsAndSupportsExplicitSkillWithBlankMessage() throws Exception {
		HttpClient client = client();
		JsonNode agents = this.json.readTree(call(client, "GET", "/agents", null, 200));
		JsonNode agent = agents.get(0);
		assertThat(agent.get("skills").isArray()).isTrue();
		assertThat(agent.get("skills").size()).isEqualTo(1);
		assertThat(agent.get("skills").get(0).get("name").asString()).isEqualTo("demo-guide");
		assertThat(agent.get("skills").get(0).get("description").asString()).isEqualTo("Demo 使用指南");

		String id = createSession(client, "{\"title\":\"skills\",\"agentId\":\"chat\"}").get("id").asString();
		call(client, "POST", "/sessions/" + id + "/messages",
				"{\"message\":\"help\",\"skill\":\"unknown\"}", 400);
		call(client, "POST", "/sessions/" + id + "/messages", "{\"message\":\"   \"}", 400);
		call(client, "POST", "/sessions/" + id + "/messages",
				"{\"message\":\"help\",\"skill\":\"demo-guide\"}", 200);
		awaitDone(client, id, "help");
		assertThat(RUNS.get(0).skill()).isEqualTo("demo-guide");
		JsonNode withMessage = userEvent(client, id);
		assertThat(withMessage.get("data").get("skill").asString()).isEqualTo("demo-guide");
		assertThat(withMessage.get("data").get("text").asString()).isEqualTo("help");

		String blankId = createSession(client, "{\"title\":\"blank\",\"agentId\":\"chat\"}").get("id").asString();
		call(client, "POST", "/sessions/" + blankId + "/messages",
				"{\"message\":\"\",\"skill\":\"demo-guide\"}", 200);
		awaitDone(client, blankId, "ok");
		assertThat(RUNS.get(1).skill()).isEqualTo("demo-guide");
		JsonNode blank = userEvent(client, blankId);
		assertThat(blank.get("data").get("skill").asString()).isEqualTo("demo-guide");
		assertThat(blank.get("data").get("text").asString()).isEmpty();
	}

	@Test
	void forkAndImportPreserveAttachmentsAndValidateImports() throws Exception {
		HttpClient client = client();
		JsonNode session = createSession(client,
				"{\"title\":\"files\",\"agentId\":\"chat\",\"model\":\"vision\"}");
		String id = session.get("id").asString();
		String submitted = call(client, "POST", "/sessions/" + id + "/messages", """
				{"message":"see image","model":"vision","attachments":[
				{"name":"a.png","mimeType":"image/png","data":"aGVsbG8="}]}
				""", 200);
		String turnId = this.json.readTree(submitted).get("turnId").asString();
		awaitDone(client, id, "see image");

		String exported = call(client, "GET", "/sessions/" + id + "/export", null, 200);
		JsonNode exportedArchive = this.json.readTree(exported);
		assertAttachment(exportedArchive.get("turns").get(0).get("attachments"));

		JsonNode forked = this.json.readTree(call(client, "POST", "/sessions/" + id + "/fork",
				this.json.writeValueAsString(Map.of("turnId", turnId)), 200));
		String forkId = forked.get("id").asString();
		assertThat(forkId).isNotEqualTo(id);
		JsonNode forkEvent = userEvent(client, forkId);
		assertThat(forkEvent.get("data").get("text").asString()).isEqualTo("see image");
		assertAttachment(forkEvent.get("data").get("attachments"));
		assertThat(call(client, "GET", "/sessions/" + forkId + "/export", null, 200))
				.contains("see image", "ok", "aGVsbG8=");

		JsonNode imported = this.json.readTree(call(client, "POST", "/sessions/import", exported, 200));
		JsonNode importedEvent = userEvent(client, imported.get("id").asString());
		assertThat(importedEvent.get("data").get("text").asString()).isEqualTo("see image");
		assertAttachment(importedEvent.get("data").get("attachments"));

		JsonNode legacy = this.json.readTree(call(client, "POST", "/sessions/import", """
				{"title":"legacy","agentId":"chat","turns":[{"message":"hello","result":"world"}]}
				""", 200));
		JsonNode legacyEvent = userEvent(client, legacy.get("id").asString());
		assertThat(legacyEvent.get("data").get("attachments").isArray()).isTrue();
		assertThat(legacyEvent.get("data").get("attachments").size()).isZero();

		Map<String, Object> badMime = Map.of("name", "a.exe", "mimeType", "application/octet-stream", "data",
				"aGVsbG8=");
		Map<String, Object> badName = Map.of("name", "../evil.txt", "mimeType", "text/plain", "data", "aGVsbG8=");
		Map<String, Object> badPdf = Map.of("name", "a.pdf", "mimeType", "application/pdf", "data", "aGVsbG8=");
		List<Map<String, Object>> tooMany = List.of(badName, badName, badName, badName, badName);
		for (List<Map<String, Object>> attachments : List.of(List.of(badMime), List.of(badName), List.of(badPdf),
				tooMany)) {
			String archive = this.json.writeValueAsString(Map.of("title", "bad", "agentId", "chat", "turns",
					List.of(Map.of("message", "hi", "result", "ok", "attachments", attachments))));
			call(client, "POST", "/sessions/import", archive, 400);
		}
	}

	private static void assertAttachment(JsonNode attachments) {
		assertThat(attachments.isArray()).isTrue();
		assertThat(attachments.size()).isEqualTo(1);
		assertThat(attachments.get(0).get("name").asString()).isEqualTo("a.png");
		assertThat(attachments.get(0).get("mimeType").asString()).isEqualTo("image/png");
		assertThat(attachments.get(0).get("data").asString()).isEqualTo("aGVsbG8=");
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
