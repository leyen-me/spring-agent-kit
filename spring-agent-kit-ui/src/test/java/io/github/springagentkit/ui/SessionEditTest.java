package io.github.springagentkit.ui;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;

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

@SpringBootTest(classes = SessionEditTest.App.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = "spring-agent-kit.storage.url=jdbc:sqlite::memory:")
@Timeout(20)
class SessionEditTest {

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
							List.of(new SkillInfo("demo-guide", "Demo guide"))));
				}

				@Override
				public void run(AgentRun request, AgentChannel channel) {
					RUNS.add(request);
					if ("fail".equals(request.message())) {
						throw new IllegalStateException("failed");
					}
					if ("ask".equals(request.message())) {
						String answer = channel.ask("question", Map.of("text", "why?"));
						channel.emit("delta", Map.of("text", answer));
						channel.emit("final", Map.of("text", answer));
						return;
					}
					String reply = request.history().size() + request.message();
					channel.emit("delta", Map.of("text", reply));
					channel.emit("final", Map.of("text", reply));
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

	private HttpRequest.Builder request(HttpClient client, String path) {
		return HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/agent/api/sessions" + path))
				.timeout(Duration.ofSeconds(5));
	}

	private String call(HttpClient client, String method, String path, String body, int expected) throws Exception {
		var builder = request(client, path);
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

	private String preferences(HttpClient client) throws Exception {
		var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/agent/api/preferences"))
				.timeout(Duration.ofSeconds(5)).build();
		var response = client.send(request, HttpResponse.BodyHandlers.ofString());
		assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
		return response.body();
	}

	private String create(HttpClient client, String title) throws Exception {
		return "/" + json.readTree(call(client, "POST", "",
				json.writeValueAsString(Map.of("title", title, "agentId", "chat")), 200)).get("id").asString();
	}

	private String submit(HttpClient client, String path, String body) throws Exception {
		return json.readTree(call(client, "POST", path + "/messages", body, 200)).get("turnId").asString();
	}

	private String edit(HttpClient client, String path, String body, int expected) throws Exception {
		return call(client, "POST", path + "/edit", body, expected);
	}

	private List<JsonNode> eventsUntil(HttpClient client, String path, Predicate<JsonNode> stop) throws Exception {
		List<JsonNode> events = new ArrayList<>();
		var stream = request(client, path + "/events").build();
		try (var lines = client.send(stream, HttpResponse.BodyHandlers.ofLines()).body()) {
			var iterator = lines.iterator();
			while (iterator.hasNext()) {
				String line = iterator.next();
				if (!line.startsWith("data:")) {
					continue;
				}
				var event = json.readTree(line.substring(5));
				events.add(event);
				if (stop.test(event)) {
					break;
				}
			}
		}
		return events;
	}

	private JsonNode session(HttpClient client, String path) throws Exception {
		return json.readTree(call(client, "GET", path, null, 200));
	}

	private void awaitExport(HttpClient client, String path, String... fragments) {
		await().untilAsserted(() -> {
			String export = call(client, "GET", path + "/export", null, 200);
			assertThat(export).contains(fragments);
		});
	}

	@Test
	void editMiddleTurnRemovesTargetAndLaterTurnsAndCompactsEvents() throws Exception {
		HttpClient client = client();
		String path = create(client, "Keep Title");
		String firstTurn = submit(client, path, "{\"message\":\"first\"}");
		awaitExport(client, path, "0first");
		String secondTurn = submit(client, path, "{\"message\":\"second\"}");
		awaitExport(client, path, "2second");
		String thirdTurn = submit(client, path, "{\"message\":\"third\"}");
		awaitExport(client, path, "4third");

		String edited = edit(client, path, json.writeValueAsString(Map.of(
				"turnId", secondTurn, "message", "edited", "clientMessageId", "edit-middle",
				"reasoningLevel", "low")), 200);
		String editedTurn = json.readTree(edited).get("turnId").asString();
		assertThat(editedTurn).isNotIn(firstTurn, secondTurn, thirdTurn);
		awaitExport(client, path, "2edited", "first");
		var export = json.readTree(call(client, "GET", path + "/export", null, 200));
		assertThat(export.get("title").asString()).isEqualTo("Keep Title");
		assertThat(export.get("turns").size()).isEqualTo(2);
		assertThat(export.toString()).doesNotContain("second", "third", secondTurn, thirdTurn);
		assertThat(session(client, path).get("reasoningLevel").asString()).isEqualTo("low");
		assertThat(preferences(client)).contains("\"reasoningLevel\":\"low\"");

		var events = eventsUntil(client, path,
				event -> "done".equals(event.get("type").asString())
						&& editedTurn.equals(event.get("turnId").asString()));
		assertThat(events).hasSize(10);
		for (int i = 0; i < events.size(); i++) {
			assertThat(events.get(i).get("id").asLong()).isEqualTo(i + 1);
			String expectedTurn = i < 5 ? firstTurn : editedTurn;
			assertThat(events.get(i).get("turnId").asString()).isEqualTo(expectedTurn);
		}
		assertThat(events.subList(0, 5)).extracting(event -> event.get("type").asString())
				.containsExactly("queued", "user", "delta", "final", "done");
		assertThat(events.subList(5, 10)).extracting(event -> event.get("type").asString())
				.containsExactly("queued", "user", "delta", "final", "done");
		assertThat(events).noneMatch(event -> event.toString().contains(thirdTurn)
				|| event.toString().contains(secondTurn));

		var reconnect = request(client, path + "/events").header("Last-Event-ID", "5").build();
		try (var lines = client.send(reconnect, HttpResponse.BodyHandlers.ofLines()).body()) {
			String line = lines.filter(item -> item.startsWith("data:")).findFirst().orElseThrow();
			var event = json.readTree(line.substring(5));
			assertThat(event.get("id").asLong()).isEqualTo(6);
			assertThat(event.get("type").asString()).isEqualTo("queued");
			assertThat(event.get("turnId").asString()).isEqualTo(editedTurn);
		}
		assertThat(RUNS.get(RUNS.size() - 1).message()).isEqualTo("edited");
	}

	@Test
	void editFirstTurnStartsFreshKeepingSessionId() throws Exception {
		HttpClient client = client();
		String path = create(client, "Same Session");
		String firstTurn = submit(client, path, "{\"message\":\"first\"}");
		awaitExport(client, path, "0first");
		submit(client, path, "{\"message\":\"second\"}");
		awaitExport(client, path, "2second");

		String edited = edit(client, path, json.writeValueAsString(Map.of(
				"turnId", firstTurn, "message", "newfirst", "clientMessageId", "edit-first")), 200);
		String editedTurn = json.readTree(edited).get("turnId").asString();
		awaitExport(client, path, "0newfirst");
		var export = json.readTree(call(client, "GET", path + "/export", null, 200));
		assertThat(export.get("title").asString()).isEqualTo("Same Session");
		assertThat(export.get("turns").size()).isEqualTo(1);
		assertThat(export.toString()).doesNotContain("\"message\":\"first\"", "\"message\":\"second\"", "0first", "2second");
		assertThat(session(client, path).get("id").asString()).isEqualTo(path.substring(1));
		var events = eventsUntil(client, path,
				event -> "done".equals(event.get("type").asString()));
		assertThat(events).extracting(event -> event.get("id").asLong()).containsExactly(1L, 2L, 3L, 4L, 5L);
		assertThat(events).allMatch(event -> editedTurn.equals(event.get("turnId").asString()));
	}

	@Test
	void editAllowsFailedAndCancelledTurns() throws Exception {
		HttpClient client = client();
		String failedPath = create(client, "Failed");
		String failedTurn = submit(client, failedPath, "{\"message\":\"fail\"}");
		await().untilAsserted(() -> assertThat(call(client, "GET", failedPath, null, 200))
				.contains("\"status\":\"error\""));
		edit(client, failedPath, json.writeValueAsString(Map.of(
				"turnId", failedTurn, "message", "recovered", "clientMessageId", "edit-failed")), 200);
		awaitExport(client, failedPath, "0recovered");
		assertThat(call(client, "GET", failedPath, null, 200)).contains("\"status\":\"idle\"");

		String cancelledPath = create(client, "Cancelled");
		String cancelledTurn = submit(client, cancelledPath, "{\"message\":\"ask\"}");
		await().untilAsserted(() -> assertThat(call(client, "GET", cancelledPath, null, 200))
				.contains("\"status\":\"waiting_user\""));
		call(client, "POST", cancelledPath + "/cancel", "{}", 200);
		await().untilAsserted(() -> assertThat(call(client, "GET", cancelledPath, null, 200))
				.contains("\"status\":\"idle\""));
		edit(client, cancelledPath, json.writeValueAsString(Map.of(
				"turnId", cancelledTurn, "message", "aftercancel", "clientMessageId", "edit-cancelled")), 200);
		awaitExport(client, cancelledPath, "0aftercancel");
		var events = eventsUntil(client, cancelledPath,
				event -> "done".equals(event.get("type").asString()));
		assertThat(events).extracting(event -> event.get("id").asLong())
				.containsExactly(1L, 2L, 3L, 4L, 5L);
	}

	@Test
	void editValidatesInputsConflictsOwnershipAndSelection() throws Exception {
		HttpClient client = client();
		String path = create(client, "Validation");
		String firstTurn = submit(client, path, "{\"message\":\"first\",\"clientMessageId\":\"original\"}");
		awaitExport(client, path, "0first");

		edit(client, path, "{\"message\":\"x\",\"clientMessageId\":\"no-turn\"}", 400);
		edit(client, path, "{\"turnId\":\"   \",\"message\":\"x\",\"clientMessageId\":\"blank-turn\"}", 400);
		edit(client, path, json.writeValueAsString(Map.of(
				"turnId", "missing", "message", "x", "clientMessageId", "missing-turn")), 404);
		edit(client, path, json.writeValueAsString(Map.of(
				"turnId", firstTurn, "message", "   ", "clientMessageId", "blank-message")), 400);
		edit(client, path, json.writeValueAsString(Map.of(
				"turnId", firstTurn, "message", "x", "skill", "unknown", "clientMessageId", "bad-skill")), 400);
		edit(client, path, json.writeValueAsString(Map.of(
				"turnId", firstTurn, "message", "x", "mode", "bogus", "clientMessageId", "bad-mode")), 400);
		edit(client, path, json.writeValueAsString(Map.of(
				"turnId", firstTurn, "message", "x", "clientMessageId", "original")), 409);
		edit(client, path, json.writeValueAsString(Map.of(
				"turnId", firstTurn, "message", "pic", "clientMessageId", "image-no-vision",
				"attachments", List.of(Map.of("name", "a.png", "mimeType", "image/png", "data", "iVBORw0KGgo=")))),
				400);
		edit(client, path, json.writeValueAsString(Map.of(
				"turnId", firstTurn, "message", "pic", "model", "unknown", "clientMessageId", "bad-model")), 400);
		edit(client, path, json.writeValueAsString(Map.of(
				"turnId", firstTurn, "message", "pic", "model", "vision", "reasoningLevel", "high",
				"clientMessageId", "bad-reasoning")), 400);
		assertThat(call(client, "GET", path + "/export", null, 200)).contains("0first").doesNotContain("pic");
		assertThat(session(client, path).get("model").asString()).isEqualTo("text");

		edit(client, path, json.writeValueAsString(Map.of(
				"turnId", firstTurn, "message", "pic", "skill", "demo-guide", "model", "vision",
				"reasoningLevel", "medium", "clientMessageId", "vision-edit",
				"attachments", List.of(Map.of("name", "a.png", "mimeType", "image/png", "data", "iVBORw0KGgo=")))),
				200);
		awaitExport(client, path, "0pic", "a.png", "iVBORw0KGgo=");
		var updated = session(client, path);
		assertThat(updated.get("model").asString()).isEqualTo("vision");
		assertThat(updated.get("reasoningLevel").asString()).isEqualTo("medium");
		assertThat(preferences(client)).contains("\"reasoningLevel\":\"medium\"");
		var userEvents = eventsUntil(client, path,
				event -> "user".equals(event.get("type").asString()));
		var user = userEvents.get(userEvents.size() - 1).get("data");
		assertThat(user.get("skill").asString()).isEqualTo("demo-guide");
		assertThat(user.get("attachments").get(0).get("name").asString()).isEqualTo("a.png");
		assertThat(user.get("attachments").get(0).get("data").asString()).isEqualTo("iVBORw0KGgo=");
		assertThat(RUNS.get(RUNS.size() - 1).skill()).isEqualTo("demo-guide");

		String otherPath = create(client, "Other");
		String otherTurn = submit(client, otherPath, "{\"message\":\"other\"}");
		awaitExport(client, otherPath, "0other");
		edit(client, path, json.writeValueAsString(Map.of(
				"turnId", otherTurn, "message", "x", "clientMessageId", "cross-turn")), 404);
		edit(client, "/" + UUID.randomUUID(), json.writeValueAsString(Map.of(
				"turnId", otherTurn, "message", "x", "clientMessageId", "unknown-session")), 404);

		HttpClient stranger = client();
		String strangerPath = create(stranger, "Stranger");
		String strangerTurn = submit(stranger, strangerPath, "{\"message\":\"private\"}");
		awaitExport(stranger, strangerPath, "0private");
		edit(client, strangerPath, json.writeValueAsString(Map.of(
				"turnId", strangerTurn, "message", "hijack", "clientMessageId", "owned-check")), 404);

		String waitingPath = create(client, "Busy");
		String waitingTurn = submit(client, waitingPath, "{\"message\":\"ask\"}");
		await().untilAsserted(() -> assertThat(call(client, "GET", waitingPath, null, 200))
				.contains("\"status\":\"waiting_user\""));
		edit(client, waitingPath, json.writeValueAsString(Map.of(
				"turnId", waitingTurn, "message", "blocked", "clientMessageId", "busy-edit")), 409);
		submit(client, waitingPath, "{\"message\":\"queued\"}");
		edit(client, waitingPath, json.writeValueAsString(Map.of(
				"turnId", waitingTurn, "message", "blocked", "clientMessageId", "queued-edit")), 409);
		call(client, "POST", waitingPath + "/cancel", "{}", 200);
	}

}
