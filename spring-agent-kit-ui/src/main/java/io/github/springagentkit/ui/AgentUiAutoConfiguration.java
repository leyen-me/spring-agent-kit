package io.github.springagentkit.ui;

import java.io.IOException;

import io.github.springagentkit.autoconfigure.AgentKitAutoConfiguration;
import io.github.springagentkit.core.AgentEngine;
import io.github.springagentkit.core.AgentService;
import jakarta.servlet.http.HttpServletResponse;
import org.thymeleaf.spring6.SpringTemplateEngine;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.stereotype.Controller;

/**
 * Registers the built-in Agent UI controller when running as a servlet web
 * application and Thymeleaf is available.
 */
@AutoConfiguration(after = AgentKitAutoConfiguration.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass({ Controller.class, SpringTemplateEngine.class })
@ConditionalOnBean(AgentService.class)
@ConditionalOnProperty(prefix = "spring-agent-kit", name = "enabled", havingValue = "true", matchIfMissing = true)
@ConditionalOnProperty(prefix = "spring-agent-kit.ui", name = "enabled", havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties({AgentUiProperties.class, AgentStorageProperties.class})
public class AgentUiAutoConfiguration {

	@Bean
	@ConditionalOnMissingBean
	public AgentUiController agentUiController(AgentService agentService, AgentUiProperties properties,
			AgentUserProvider users, ObjectProvider<DocumentParser> parser) {
		return new AgentUiController(agentService, properties, users, parser.getIfAvailable() != null);
	}

	@Bean
	@ConditionalOnMissingBean
	AgentUserProvider agentUserProvider(AgentUiProperties properties, HttpServletResponse response) {
		return new DefaultAgentUserProvider(properties, response);
	}

	@Bean
	AgentRequestLimits agentRequestLimits() {
		return new AgentRequestLimits();
	}

	@Bean
	SessionStore agentSessionStore(AgentStorageProperties properties) throws IOException {
		return new SessionStore(properties);
	}

	@Bean
	SessionRuntime agentSessionRuntime(AgentEngine engine, SessionStore store, ObjectProvider<DocumentParser> parser) {
		return new SessionRuntime(engine, store, parser.getIfAvailable());
	}

	@Bean
	SessionEvents agentSessionEvents(SessionStore store) {
		return new SessionEvents(store);
	}

	@Bean
	ApplicationListener<ContextClosedEvent> agentShutdown(ApplicationContext context, SessionRuntime runtime,
			SessionEvents events, ObjectProvider<AgentUiController> controller) {
		return event -> {
			if (event.getApplicationContext() == context) {
				events.close();
				controller.ifAvailable(AgentUiController::shutdown);
				runtime.stop();
			}
		};
	}

	@Bean
	SessionController agentSessionController(AgentUserProvider users, AgentEngine engine, SessionStore store,
			SessionRuntime runtime, SessionEvents events) {
		return new SessionController(users, engine, store, runtime, events);
	}

}
