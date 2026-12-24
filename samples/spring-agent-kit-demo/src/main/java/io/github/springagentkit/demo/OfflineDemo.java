package io.github.springagentkit.demo;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;

import io.github.springagentkit.core.AgentChannel;
import io.github.springagentkit.core.AgentEngine;
import io.github.springagentkit.core.AgentInfo;
import io.github.springagentkit.core.AgentRun;
import io.github.springagentkit.core.AgentService;
import reactor.core.publisher.Flux;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("offline")
class OfflineDemo {

	@Bean
	AgentService offlineService() {
		return message -> Flux.just("Offline: ", message);
	}

	@Bean
	AgentEngine offlineEngine() {
		return new AgentEngine() {
			@Override
			public List<AgentInfo> agents() {
				return List.of(new AgentInfo("offline", "Offline", List.of("demo")));
			}

			@Override
			public void run(AgentRun request, AgentChannel channel) {
				String response = "**Offline** · " + request.message();
				if (request.message().equals("/demo")) {
					channel.emit("plan", Map.of("text", "Prepare a sample report"));
					String period = channel.ask("question", Map.of("questions", List.of(Map.of(
							"header", "Report period",
							"question", "Report period?",
							"multiple", false,
							"custom", true,
							"options", List.of(
									Map.of("label", "Week", "description", "Weekly report"),
									Map.of("label", "Month", "description", "Monthly report"))))));
					String description = "Generate the sample report";
					String approval = channel.ask("permission", Map.of("name", "simulateReport",
							"description", description, "arguments", Map.of("period", period)));
					boolean allowed = approval.equals("allow");
					channel.emit("tool", Map.of("name", "simulateReport", "description", description, "id", "sample",
							"status", allowed ? "succeeded" : "denied"));
					response = allowed ? "### Example report\n\nPeriod: " + period + "\n\n- Orders: **23**\n- Returns: **2**"
							: "Report skipped.";
				}
				String text = response;
				text.codePoints().limit(512).forEachOrdered(code -> {
					if (channel.cancelled()) {
						throw new CancellationException();
					}
					try {
						Thread.sleep(55);
					}
					catch (InterruptedException ex) {
						Thread.currentThread().interrupt();
						throw new CancellationException();
					}
					channel.emit("delta", Map.of("text", Character.toString(code)));
				});
				channel.emit("final", Map.of("text", text));
			}
		};
	}

}
