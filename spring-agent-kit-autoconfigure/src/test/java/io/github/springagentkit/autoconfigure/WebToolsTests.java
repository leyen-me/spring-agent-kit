package io.github.springagentkit.autoconfigure;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.Flow;

import io.github.springagentkit.core.AgentDefinition;
import org.junit.jupiter.api.Test;

import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class WebToolsTests {

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
			.withUserConfiguration(AgentWebAutoConfiguration.class);

	@Test
	void webToolsRequireExplicitConfiguration() {
		runner.run(context -> assertThat(context).doesNotHaveBean(WebFetchTool.class)
				.doesNotHaveBean(AgentWebAutoConfiguration.SearchTool.class));
		runner.withPropertyValues("spring-agent-kit.web.allowed-origins[0]=https://docs.example.org")
				.withBean(WebSearchProvider.class, () -> query -> "Result: " + query)
				.run(context -> {
					var catalog = new AgentCatalog(context, new AgentKitProperties());
					var agent = AgentDefinition.of("demo", "Demo", null, List.of("web_fetch", "web_search"));
					assertThat(catalog.tools(List.of(agent))).containsOnlyKeys("web_fetch", "web_search");
					var search = context.getBean(AgentWebAutoConfiguration.SearchTool.class);
					assertThat(search.search("  hello ")).isEqualTo("Result: hello");
					assertThatThrownBy(() -> search.search(" ")).isInstanceOf(IllegalArgumentException.class);
				});
	}

	@Test
	void restrictsRequestsToExactHttpsOrigin() {
		var tool = new WebFetchTool(List.of("https://docs.example.org/"));
		assertThat(tool.approved("https://DOCS.example.org:443/manual?q=a").getPath()).isEqualTo("/manual");
		for (String url : List.of("http://docs.example.org", "https://docs.example.org:8080",
				"https://user@docs.example.org", "https://docs.example.org.example.com", "file:///docs",
				"https://docs.example.org/#section", "https://docs.example.org%2f@127.0.0.1")) {
			assertThatThrownBy(() -> tool.approved(url)).isInstanceOf(IllegalArgumentException.class);
		}
		assertThatThrownBy(() -> new WebFetchTool(List.of("https://docs.example.org/path")))
				.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void cancelsStreamBeforeBufferingOversizedResponse() {
		var subscription = mock(Flow.Subscription.class);
		var subscriber = new WebFetchTool.LimitedBody();
		subscriber.onSubscribe(subscription);
		subscriber.onNext(List.of(ByteBuffer.allocate(256 * 1024)));
		subscriber.onNext(List.of(ByteBuffer.allocate(1)));
		verify(subscription).cancel();
		assertThatThrownBy(() -> subscriber.getBody().toCompletableFuture().join()).hasCauseInstanceOf(IOException.class);
	}
}
