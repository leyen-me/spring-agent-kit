package io.github.springagentkit.ui;

import io.github.springagentkit.autoconfigure.AgentKitAutoConfiguration;
import io.github.springagentkit.core.AgentService;
import org.thymeleaf.spring6.SpringTemplateEngine;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Controller;

/**
 * Registers the built-in Agent UI controller when running as a servlet web
 * application and Thymeleaf is available.
 */
@AutoConfiguration(after = AgentKitAutoConfiguration.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass({ Controller.class, SpringTemplateEngine.class })
@ConditionalOnBean(AgentService.class)
@ConditionalOnProperty(prefix = "spring-agent-kit.ui", name = "enabled", havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties(AgentUiProperties.class)
public class AgentUiAutoConfiguration {

	@Bean
	@ConditionalOnMissingBean
	public AgentUiController agentUiController(AgentService agentService, AgentUiProperties properties) {
		return new AgentUiController(agentService, properties);
	}

}
