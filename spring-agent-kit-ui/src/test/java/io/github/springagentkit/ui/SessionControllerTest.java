package io.github.springagentkit.ui;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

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

	private String create() throws Exception {
		return "/" + json.readTree(send("", "{}", 200)).get("id").asString();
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
			assertThat(response.body()).as(path).contains("data-api=\"/agent/api/chat\"", "id=\"sak-app\"")
					.containsPattern("/spring-agent-kit/agent\\.css\\?v=[0-9a-f]{16}")
					.containsPattern("/spring-agent-kit/agent\\.js\\?v=[0-9a-f]{16}");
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
		send(path + "/messages", " ".repeat(8 * 1024 * 1024) + "{}", 413);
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
