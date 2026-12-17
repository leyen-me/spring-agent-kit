package io.github.springagentkit.ui;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;

import io.github.springagentkit.core.AgentChannel;
import io.github.springagentkit.core.AgentEngine;
import io.github.springagentkit.core.AgentInfo;
import io.github.springagentkit.core.AgentRun;
import io.github.springagentkit.core.AgentService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import reactor.core.publisher.Flux;

import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = AgentUiThemeControllerTest.App.class,
		webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = { "spring-agent-kit.storage.url=jdbc:sqlite::memory:",
				"spring-agent-kit.ui.accent-color=#2563EB" })
@Timeout(20)
class AgentUiThemeControllerTest {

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
				}
			};
		}

	}

	private final HttpClient client = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();

	@LocalServerPort
	int port;

	@Test
	void injectsAccentPaletteIntoRootAndSessionRoutes() throws Exception {
		String sessionId = UUID.randomUUID().toString();
		for (String path : List.of("/agent", "/agent/c/" + sessionId)) {
			var response = this.client.send(
					HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + path)).build(),
					HttpResponse.BodyHandlers.ofString());
			assertThat(response.statusCode()).as(path).isEqualTo(200);
			assertThat(response.body()).as(path)
					.contains("--accent: #2563eb", "--tint: #e5ecfd", "--brand-a: #2563eb", "--brand-b: #1a45a5",
							":root[data-theme=dark] { --accent: #87a9f4; --tint: #1b2a44; }");
		}
	}

}
