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
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;

import io.github.springagentkit.core.AgentChannel;
import io.github.springagentkit.core.AgentEngine;
import io.github.springagentkit.core.AgentInfo;
import io.github.springagentkit.core.AgentRun;
import io.github.springagentkit.core.AgentService;
import io.github.springagentkit.core.ModelInfo;
import io.github.springagentkit.core.SkillInfo;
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

@SpringBootTest(classes = SessionQueueTest.App.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = "spring-agent-kit.storage.url=jdbc:sqlite::memory:")
@Timeout(20)
class SessionQueueTest {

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
					if ("ask".equals(request.message()) || "asksteer".equals(request.message())) {
						String answer = channel.ask("question", Map.of("text", "why?"));
						if ("asksteer".equals(request.message())) {
							String steer = channel.pollSteer();
							channel.emit("final", Map.of("text", "steer:" + steer));
						}
						else {
							channel.emit("final", Map.of("text", answer));
						}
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
			case "DELETE" -> builder.DELETE();
			case "POST" -> builder.POST(HttpRequest.BodyPublishers.ofString(body == null ? "" : body));
			default -> throw new IllegalArgumentException(method);
		}
		var response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
		assertThat(response.statusCode()).as(response.body()).isEqualTo(expected);
		return response.body();
	}

	private String create(HttpClient client, String title) throws Exception {
		return "/" + json.readTree(call(client, "POST", "",
				json.writeValueAsString(Map.of("title", title, "agentId", "chat")), 200)).get("id").asString();
	}

	private String submit(HttpClient client, String path, String body) throws Exception {
		return json.readTree(call(client, "POST", path + "/messages", body, 200)).get("turnId").asString();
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

	private void awaitStatus(HttpClient client, String path, String status) {
		await().untilAsserted(() -> assertThat(call(client, "GET", path, null, 200))
				.contains("\"status\":\"" + status + "\""));
	}

	@Test
	void queuedEventCarriesMetadataAndRemovingQueuedRunsNextTurn() throws Exception {
		HttpClient client = client();
		String path = create(client, "Queue");
		String activeTurn = submit(client, path, "{\"message\":\"ask\"}");
		awaitStatus(client, path, "waiting_user");
		String queuedOne = submit(client, path, json.writeValueAsString(Map.of(
				"message", "queued-one", "skill", "demo-guide", "mode", "queue", "model", "vision",
				"reasoningLevel", "medium", "clientMessageId", "queue-one",
				"attachments", List.of(Map.of("name", "note.txt", "mimeType", "text/plain", "data", "aGVsbG8=")))));
		String queuedTwo = submit(client, path, "{\"message\":\"queued-two\",\"clientMessageId\":\"queue-two\"}");

		var queuedEvents = eventsUntil(client, path,
				event -> "queued".equals(event.get("type").asString())
						&& queuedOne.equals(event.get("turnId").asString()));
		var queuedData = queuedEvents.get(queuedEvents.size() - 1).get("data");
		assertThat(queuedData.get("text").asString()).isEqualTo("queued-one");
		assertThat(queuedData.get("skill").asString()).isEqualTo("demo-guide");
		assertThat(queuedData.get("mode").asString()).isEqualTo("queue");
		assertThat(queuedData.get("model").asString()).isEqualTo("vision");
		assertThat(queuedData.get("reasoningLevel").asString()).isEqualTo("medium");
		assertThat(queuedData.get("attachments").size()).isEqualTo(1);
		assertThat(queuedData.get("attachments").get(0).get("name").asString()).isEqualTo("note.txt");
		assertThat(queuedData.get("attachments").get(0).get("mimeType").asString()).isEqualTo("text/plain");
		assertThat(queuedData.get("attachments").get(0).get("data").asString()).isEqualTo("aGVsbG8=");

		assertThat(call(client, "DELETE", path + "/queued/" + queuedOne, null, 200)).contains("\"accepted\":true");
		call(client, "DELETE", path + "/queued/" + queuedOne, null, 404);
		call(client, "POST", path + "/cancel", "{}", 200);
		await().untilAsserted(() -> {
			String exported = call(client, "GET", path + "/export", null, 200);
			assertThat(exported).contains("queued-two", "0queued-two").doesNotContain("queued-one");
		});
		var export = json.readTree(call(client, "GET", path + "/export", null, 200));
		assertThat(export.get("turns").size()).isEqualTo(1);

		var events = eventsUntil(client, path,
				event -> "done".equals(event.get("type").asString())
						&& queuedTwo.equals(event.get("turnId").asString()));
		assertThat(events).noneMatch(event -> "queued-one".equals(event.get("turnId").asString())
				&& "user".equals(event.get("type").asString()));
		assertThat(events).anyMatch(event -> queuedOne.equals(event.get("turnId").asString())
				&& "cancelled".equals(event.get("type").asString())
				&& "".equals(event.get("data").get("text").asString()));
		assertThat(events).anyMatch(event -> queuedTwo.equals(event.get("turnId").asString())
				&& "done".equals(event.get("type").asString()));
		assertThat(events).anyMatch(event -> activeTurn.equals(event.get("turnId").asString())
				&& "cancelled".equals(event.get("type").asString()));
	}

	@Test
	void removeQueuedValidatesStateOwnershipAndRaceSafety() throws Exception {
		HttpClient client = client();
		String path = create(client, "States");
		String doneTurn = submit(client, path, "{\"message\":\"done\"}");
		await().untilAsserted(() -> assertThat(call(client, "GET", path + "/export", null, 200))
				.contains("0done"));
		call(client, "DELETE", path + "/queued/" + doneTurn, null, 409);
		call(client, "DELETE", path + "/queued/missing-turn", null, 404);
		call(client, "DELETE", "/" + UUID.randomUUID() + "/queued/missing-turn", null, 404);

		String busyPath = create(client, "Busy");
		String activeTurn = submit(client, busyPath, "{\"message\":\"ask\"}");
		awaitStatus(client, busyPath, "waiting_user");
		call(client, "DELETE", busyPath + "/queued/" + activeTurn, null, 409);
		String queuedTurn = submit(client, busyPath, "{\"message\":\"waiting\",\"clientMessageId\":\"waiting\"}");

		HttpClient stranger = client();
		call(stranger, "DELETE", busyPath + "/queued/" + queuedTurn, null, 404);
		HttpClient racer = HttpClient.newBuilder()
				.cookieHandler(((CookieManager) client.cookieHandler().orElseThrow())).build();
		CompletableFuture<HttpResponse<String>> first = racer.sendAsync(
				request(racer, busyPath + "/queued/" + queuedTurn).DELETE().build(),
				HttpResponse.BodyHandlers.ofString());
		CompletableFuture<HttpResponse<String>> second = racer.sendAsync(
				request(racer, busyPath + "/queued/" + queuedTurn).DELETE().build(),
				HttpResponse.BodyHandlers.ofString());
		int firstStatus = first.join().statusCode();
		int secondStatus = second.join().statusCode();
		assertThat(List.of(firstStatus, secondStatus)).contains(200);
		assertThat(firstStatus == 200 ? secondStatus : firstStatus).isIn(404, 409);
		call(client, "POST", busyPath + "/cancel", "{}", 200);
		awaitStatus(client, busyPath, "idle");
		var busyEvents = eventsUntil(client, busyPath,
				event -> "cancelled".equals(event.get("type").asString())
						&& activeTurn.equals(event.get("turnId").asString()));
		assertThat(busyEvents.stream().filter(event -> queuedTurn.equals(event.get("turnId").asString())
				&& "cancelled".equals(event.get("type").asString()))).hasSize(1);

		String steerPath = create(client, "Steer");
		String steerActive = submit(client, steerPath, "{\"message\":\"asksteer\"}");
		awaitStatus(client, steerPath, "waiting_user");
		var waiting = eventsUntil(client, steerPath,
				event -> "question".equals(event.get("type").asString()));
		String interactionId = waiting.get(waiting.size() - 1).get("data").get("interactionId").asString();
		String steeredTurn = submit(client, steerPath,
				"{\"message\":\"steer-me\",\"mode\":\"steer\",\"clientMessageId\":\"steer-one\"}");
		call(client, "POST", steerPath + "/answers",
				json.writeValueAsString(Map.of("interactionId", interactionId, "answer", "yes")), 200);
		await().untilAsserted(() -> assertThat(call(client, "GET", steerPath + "/export", null, 200))
				.contains("steer:steer-me"));
		call(client, "DELETE", steerPath + "/queued/" + steeredTurn, null, 409);
		call(client, "DELETE", steerPath + "/queued/" + steerActive, null, 409);
	}

}
