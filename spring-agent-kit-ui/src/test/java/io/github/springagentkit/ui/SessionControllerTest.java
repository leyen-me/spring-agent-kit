package io.github.springagentkit.ui;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.CookieManager;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

import io.github.springagentkit.core.AgentChannel;
import io.github.springagentkit.core.AgentEngine;
import io.github.springagentkit.core.AgentInfo;
import io.github.springagentkit.core.AgentRun;
import io.github.springagentkit.core.AgentService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import reactor.core.publisher.Flux;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@SpringBootTest(classes = SessionControllerTest.App.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = "spring-agent-kit.storage.url=jdbc:sqlite::memory:")
@Timeout(20)
class SessionControllerTest {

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
					return List.of(new AgentInfo("demo", "Demo", List.of()));
				}

				@Override
				public void run(AgentRun request, AgentChannel channel) {
					if (request.message().equals("rich")) {
						channel.emit("reasoning", Map.of("text", "thinking"));
						channel.emit("plan", Map.of("text", "- [ ] check"));
						channel.emit("tool", Map.of("id", "call-1", "name", "lookup", "status", "done"));
						channel.emit("delta", Map.of("text", "partial "));
						channel.emit("usage", Map.of("input", 10, "output", 5, "cacheRead", 0, "cacheWrite", 0));
						channel.emit("compaction", Map.of("before", 100, "after", 40));
						channel.emit("task", Map.of("id", "task-1", "name", "job", "status", "done"));
						String answer = channel.ask("question", Map.of("text", "why?"));
						channel.emit("delta", Map.of("text", answer));
						channel.emit("final", Map.of("text", "rich answer " + answer));
						return;
					}
					if (request.message().equals("structured")) {
						String reply = channel.ask("question", Map.of("questions", List.of(
								Map.of("header", "First", "question", "First?"),
								Map.of("header", "Second", "question", "Second?", "multiple", true))));
						channel.emit("delta", Map.of("text", reply));
						channel.emit("final", Map.of("text", reply));
						return;
					}
					String reply = request.message().equals("ask") ? channel.ask("question", Map.of("text", "why?"))
							: request.history().size() + request.message();
					channel.emit("delta", Map.of("text", reply));
					channel.emit("final", Map.of("text", reply));
				}
			};
		}

	}

	private final HttpClient client = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
	private final JsonMapper json = JsonMapper.builder().build();

	@LocalServerPort
	int port;

	private HttpRequest.Builder request(String path) {
		return HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/agent/api/sessions" + path))
				.timeout(Duration.ofSeconds(5));
	}

	private String send(String path, String body, int status) throws Exception {
		var builder = request(path);
		if (body != null) {
			builder.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body));
		}
		var result = client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
		assertThat(result.statusCode()).as(result.body()).isEqualTo(status);
		return result.body();
	}

	// Declares an oversized body but sends only its first byte, which Spring MVC peeks before the size check.
	// The server may close as soon as it rejects, which would race with a client still uploading the body.
	private String statusLineForDeclaredLength(String path, int contentLength) throws IOException {
		try (var socket = new Socket("localhost", this.port)) {
			socket.setSoTimeout(5000);
			String start = "POST /agent/api/sessions" + path + " HTTP/1.1\r\n"
					+ "Host: localhost:" + this.port + "\r\n"
					+ "Content-Type: application/json\r\n"
					+ "Content-Length: " + contentLength + "\r\n"
					+ "Connection: close\r\n\r\n{";
			socket.getOutputStream().write(start.getBytes(StandardCharsets.US_ASCII));
			return new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII))
					.readLine();
		}
	}

	private String create() throws Exception {
		return "/" + json.readTree(send("", "{}", 200)).get("id").asString();
	}

	private List<tools.jackson.databind.JsonNode> eventsUntil(String path, Predicate<tools.jackson.databind.JsonNode> stop)
			throws Exception {
		List<tools.jackson.databind.JsonNode> events = new ArrayList<>();
		var stream = request(path + "/events").build();
		try (var lines = client.send(stream, HttpResponse.BodyHandlers.ofLines()).body()) {
			var iterator = lines.iterator();
			while (iterator.hasNext()) {
				String line = iterator.next();
				if (!line.startsWith("data:")) {
					continue;
				}
				var event = this.json.readTree(line.substring(5));
				events.add(event);
				if (stop.test(event)) {
					break;
				}
			}
		}
		return events;
	}

	@Test
	void gracefulShutdownCompletesOpenSubscription() throws Exception {
		var context = new SpringApplicationBuilder(App.class).run("--server.port=0",
				"--spring-agent-kit.storage.url=jdbc:sqlite::memory:",
				"--spring.lifecycle.timeout-per-shutdown-phase=8s");
		try (context) {
			port = context.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
			String path = create();
			var events = request(path + "/events").build();
			try (var body = client.send(events, HttpResponse.BodyHandlers.ofInputStream()).body()) {
				assertThat(body.read()).isEqualTo((int) ':');
				long start = System.nanoTime();
				context.close();
				assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
			}
		}
	}

	@Test
	void pathBasedSessionRoutesServeSpaAndValidateIds() throws Exception {
		String sessionId = UUID.randomUUID().toString();
		for (String path : List.of("/agent", "/agent/", "/agent/c/" + sessionId, "/agent/c/" + sessionId + "/")) {
			var response = client.send(
					HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).build(),
					HttpResponse.BodyHandlers.ofString());
			assertThat(response.statusCode()).as(path).isEqualTo(200);
			assertThat(response.headers().firstValue("Cache-Control")).as(path).hasValueSatisfying(
					value -> assertThat(value).contains("no-store"));
			assertThat(response.body()).as(path).contains("data-api=\"/agent/api/chat\"", "id=\"sak-app\"",
					"fill=\"var(--brand-a, #38ae77)\"", "fill=\"var(--brand-b, #097859)\"")
					.containsPattern("/spring-agent-kit/agent\\.css\\?v=[0-9a-f]{16}")
					.containsPattern("/spring-agent-kit/agent\\.js\\?v=[0-9a-f]{16}")
					.doesNotContain("--accent:");
		}
		byte[] content = "asset".getBytes(StandardCharsets.UTF_8);
		String hash = AgentUiController.contentVersion(content);
		assertThat(hash).matches("[0-9a-f]{16}").isEqualTo(AgentUiController.contentVersion(content));
		assertThat(hash).isNotEqualTo(AgentUiController.contentVersion("changed".getBytes(StandardCharsets.UTF_8)));
		HttpClient anonymous = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
		var scoped = anonymous.send(
				HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/agent/c/" + sessionId)).build(),
				HttpResponse.BodyHandlers.ofString());
		assertThat(scoped.statusCode()).isEqualTo(200);
		assertThat(scoped.headers().firstValue("Set-Cookie").orElseThrow())
				.contains("HttpOnly", "SameSite=Lax", "Path=/agent", "Max-Age=2592000");

		for (String invalid : List.of("/agent/c/not-a-uuid", "/agent/c/" + sessionId + "0", "/agent/c/zzzzzzzz-zzzz-zzzz-zzzz-zzzzzzzzzzzz")) {
			var response = client.send(
					HttpRequest.newBuilder(URI.create("http://localhost:" + port + invalid)).build(),
					HttpResponse.BodyHandlers.ofString());
			assertThat(response.statusCode()).as(invalid).isEqualTo(404);
		}
	}

	@Test
	void htmlIssuesScopedAnonymousIdentity() throws Exception {
		var initial = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/agent")).build();
		var response = client.send(initial, HttpResponse.BodyHandlers.ofString());
		assertThat(response.statusCode()).isEqualTo(200);
		assertThat(response.headers().firstValue("Set-Cookie").orElseThrow())
				.contains("HttpOnly", "SameSite=Lax", "Path=/agent", "Max-Age=2592000");
		assertThat(client.send(request("").build(), HttpResponse.BodyHandlers.ofString())
				.headers().firstValue("Set-Cookie")).isEmpty();
	}

	@Test
	void cancellationReleasesInteractionAndAllowsExplicitRetry() throws Exception {
		String path = create();
		send(path + "/messages", "{\"message\":\"ask\"}", 200);
		await().untilAsserted(() -> assertThat(send(path, null, 200)).contains("waiting_user"));
		send(path + "/cancel", "{}", 200);
		await().untilAsserted(() -> assertThat(send(path, null, 200)).contains("idle"));
		send(path + "/retry", "{}", 200);
		await().untilAsserted(() -> assertThat(send(path, null, 200)).contains("waiting_user"));
		send(path + "/cancel", "{}", 200);
	}

	@Test
	void pdfRequiresParserAndPayloadSizeIsBounded() throws Exception {
		String path = create();
		send(path + "/messages", """
				{"message":"hello","attachments":[{"name":"a.pdf","mimeType":"application/pdf","data":"JVBERi0="}]}
				""", 400);
		assertThat(statusLineForDeclaredLength(path + "/messages", 8 * 1024 * 1024 + 1)).startsWith("HTTP/1.1 413");
	}

	@Test
	void persistentEventsSurviveDisconnectAndRemainPrivate() throws Exception {
		String path = create();
		String body = """
				{"message":"hello","clientMessageId":"same","attachments":[{"name":"a.txt","mimeType":"text/plain","data":"YQ=="}]}
				""";
		assertThat(send(path + "/messages", body, 200)).isEqualTo(send(path + "/messages", body, 200));
		await().untilAsserted(() -> assertThat(send(path + "/export", null, 200)).contains("0hello"));
		var events = request(path + "/events").header("Last-Event-ID", "2").build();
		try (var lines = client.send(events, HttpResponse.BodyHandlers.ofLines()).body()) {
			assertThat(lines.filter(line -> line.startsWith("id:")).findFirst()).contains("id:3");
		}
		assertThat(HttpClient.newHttpClient().send(request(path + "/export").build(),
				HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(404);
		send(path + "/messages", "{\"message\":\"   \"}", 400);
		send(path + "/messages", "{\"message\":\"world\"}", 200);
		await().untilAsserted(() -> assertThat(send(path + "/export", null, 200)).contains("2world"));
		assertThat(send("?q=world", null, 200)).contains(path.substring(1));
		String copy = send("/import", send(path + "/export", null, 200), 200);
		assertThat(copy).doesNotContain(path.substring(1));
		send(path + "/fork", "{}", 200);
		send(path + "/retry", "{}", 409);
	}

	@Test
	void forkPreservesFullTurnEventsAttachmentsAndExcludesLaterTurns() throws Exception {
		String path = create();
		String submitted = send(path + "/messages", """
				{"message":"rich","attachments":[{"name":"note.txt","mimeType":"text/plain","data":"aGVsbG8="}]}
				""", 200);
		String firstTurnId = this.json.readTree(submitted).get("turnId").asString();
		await().untilAsserted(() -> assertThat(send(path, null, 200)).contains("waiting_user"));
		var waiting = eventsUntil(path, event -> "question".equals(event.get("type").asString()));
		String interactionId = waiting.get(waiting.size() - 1).get("data").get("interactionId").asString();
		send(path + "/answers", this.json.writeValueAsString(Map.of("interactionId", interactionId, "answer", "yes")),
				200);
		await().untilAsserted(() -> assertThat(send(path + "/export", null, 200)).contains("rich answer yes"));

		List<tools.jackson.databind.JsonNode> sourceEvents = eventsUntil(path,
				event -> "done".equals(event.get("type").asString())
						&& "rich answer yes".equals(event.get("data").get("text").asString()));
		send(path + "/messages", "{\"message\":\"later\"}", 200);
		await().untilAsserted(() -> assertThat(send(path + "/export", null, 200)).contains("later"));

		String forked = send(path + "/fork", this.json.writeValueAsString(Map.of("turnId", firstTurnId)), 200);
		String forkPath = "/" + this.json.readTree(forked).get("id").asString();
		assertThat(forkPath).isNotEqualTo(path);
		assertThat(send(forkPath, null, 200)).contains("\"status\":\"idle\"");
		List<tools.jackson.databind.JsonNode> forkEvents = eventsUntil(forkPath,
				event -> "done".equals(event.get("type").asString()));
		assertThat(forkEvents).hasSameSizeAs(sourceEvents);
		assertThat(forkEvents).extracting(event -> event.get("type").asString()).containsExactly("queued", "user",
				"reasoning", "plan", "tool", "delta", "usage", "compaction", "task", "question", "answered", "delta",
				"final", "done");
		String forkTurnId = forkEvents.get(0).get("turnId").asString();
		assertThat(forkTurnId).isNotEqualTo(firstTurnId);
		for (int i = 0; i < forkEvents.size(); i++) {
			var forkEvent = forkEvents.get(i);
			var sourceEvent = sourceEvents.get(i);
			assertThat(forkEvent.get("id").asLong()).isEqualTo(i + 1);
			assertThat(forkEvent.get("type").asString()).isEqualTo(sourceEvent.get("type").asString());
			assertThat(forkEvent.get("turnId").asString()).isEqualTo(forkTurnId);
			assertThat(sourceEvent.get("turnId").asString()).isEqualTo(firstTurnId);
			assertThat(forkEvent.get("data")).isEqualTo(sourceEvent.get("data"));
		}
		var userData = forkEvents.get(1).get("data");
		assertThat(userData.get("attachments").size()).isEqualTo(1);
		assertThat(userData.get("attachments").get(0).get("name").asString()).isEqualTo("note.txt");
		assertThat(userData.get("attachments").get(0).get("mimeType").asString()).isEqualTo("text/plain");
		assertThat(userData.get("attachments").get(0).get("data").asString()).isEqualTo("aGVsbG8=");
		assertThat(forkEvents).noneMatch(event -> event.toString().contains("later"));
		String forkExport = send(forkPath + "/export", null, 200);
		assertThat(forkExport).contains("rich answer yes", "note.txt", "aGVsbG8=").doesNotContain("later");
		assertThat(this.json.readTree(forkExport).get("turns").size()).isEqualTo(1);
		assertThat(send(path + "/export", null, 200)).contains("later");
	}

	@Test
	void forkRemapsParentTurnReferences() {
		Map<String, Object> remapped = SessionController.remapData(
				Map.of("text", "steer", "parentId", "old-turn"), Map.of("old-turn", "new-turn"));
		assertThat(remapped).containsEntry("parentId", "new-turn").containsEntry("text", "steer");
		Map<String, Object> unchanged = SessionController.remapData(Map.of("parentId", "other-turn"),
				Map.of("old-turn", "new-turn"));
		assertThat(unchanged).containsEntry("parentId", "other-turn");
	}

	@Test
	void structuredAnswersAreSerializedAndValidated() throws Exception {
		String path = create();
		send(path + "/messages", "{\"message\":\"structured\"}", 200);
		await().untilAsserted(() -> assertThat(send(path, null, 200)).contains("waiting_user"));
		var waiting = eventsUntil(path, event -> "question".equals(event.get("type").asString()));
		String interactionId = waiting.get(waiting.size() - 1).get("data").get("interactionId").asString();
		String idJson = this.json.writeValueAsString(interactionId);
		send(path + "/answers", "{\"interactionId\":" + idJson + "}", 400);
		send(path + "/answers", "{\"interactionId\":" + idJson + ",\"answers\":[]}", 400);
		send(path + "/answers", "{\"interactionId\":" + idJson + ",\"answers\":[null]}", 400);
		send(path + "/answers", "{\"interactionId\":" + idJson + ",\"answers\":[\"   \"]}", 400);
		send(path + "/answers", "{\"interactionId\":" + idJson
				+ ",\"answer\":\"legacy\",\"answers\":[\"structured\"]}", 400);
		send(path + "/answers", "{\"interactionId\":" + idJson + ",\"answers\":[\""
				+ "x".repeat(16385) + "\"]}", 400);
		List<String> tooMany = new ArrayList<>();
		for (int i = 0; i < 17; i++) {
			tooMany.add("a" + i);
		}
		send(path + "/answers", this.json.writeValueAsString(
				Map.of("interactionId", interactionId, "answers", tooMany)), 400);
		String body = this.json.writeValueAsString(
				Map.of("interactionId", interactionId, "answers", List.of("First answer", "Second answer")));
		assertThat(send(path + "/answers", body, 200)).contains("\"accepted\":true");
		await().untilAsserted(() -> {
			var turns = this.json.readTree(send(path + "/export", null, 200)).get("turns");
			assertThat(turns.size()).isEqualTo(1);
			assertThat(turns.get(0).get("result").asString()).isEqualTo("[\"First answer\",\"Second answer\"]");
		});
	}

	@Test
	void pendingQuestionSerializesQueueAndAcceptsOneAnswer() throws Exception {
		String path = create();
		send(path + "/messages", "{\"message\":\"ask\"}", 200);
		send(path + "/messages", "{\"message\":\"queued\"}", 200);
		String interaction;
		try (var lines = client.send(request(path + "/events").build(), HttpResponse.BodyHandlers.ofLines()).body()) {
			String event = lines.filter(line -> line.startsWith("data:") && line.contains("interactionId"))
					.findFirst().orElseThrow();
			interaction = json.readTree(event.substring(5)).get("data").get("interactionId").asString();
		}
		String body = json.writeValueAsString(Map.of("interactionId", interaction, "answer", "yes"));
		send(path + "/answers", body, 200);
		send(path + "/answers", body, 409);
		await().untilAsserted(() -> assertThat(send(path + "/export", null, 200)).contains("yes", "2queued"));
	}

}
