package io.github.springagentkit.autoconfigure;

import java.io.IOException;

import io.github.springagentkit.core.AgentEngine;
import io.github.springagentkit.core.AgentService;
import io.github.springagentkit.core.ServiceAgentEngine;
import io.github.springagentkit.core.SpringAiAgentEngine;
import io.github.springagentkit.core.ToolPolicy;
import io.github.springagentkit.core.SpringAiAgentService;
import io.github.springagentkit.core.UnavailableAgentService;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnSingleCandidate;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.util.StringUtils;

/**
 * Wires the default Spring AI backed {@link AgentService}.
 *
 * <p>If a Spring AI {@link ChatClient.Builder} is present (any model starter on the
 * classpath with a configured provider), the default agent is created on top of it.
 * Otherwise a fallback is registered that fails at call time with an actionable
 * message, so the application still starts.</p>
 */
@AutoConfiguration(afterName = "org.springframework.ai.model.chat.client.autoconfigure.ChatClientAutoConfiguration")
@ConditionalOnProperty(prefix = "spring-agent-kit", name = "enabled", havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties(AgentKitProperties.class)
public class AgentKitAutoConfiguration {

	@Bean
	@ConditionalOnBean(ChatClient.Builder.class)
	@ConditionalOnMissingBean(AgentService.class)
	public AgentService springAiAgentService(ChatClient.Builder chatClientBuilder, AgentKitProperties properties) {
		ChatClient.Builder builder = chatClientBuilder.clone();
		if (StringUtils.hasText(properties.getSystemPrompt())) {
			builder.defaultSystem(properties.getSystemPrompt());
		}
		return new SpringAiAgentService(builder.build());
	}

	@Bean
	@ConditionalOnMissingBean(AgentService.class)
	public AgentService unavailableAgentService() {
		return new UnavailableAgentService(
				"No Spring AI ChatModel is configured. Add a Spring AI model starter "
						+ "(for example spring-ai-starter-model-openai) and configure its API key.");
	}

	@Bean
	@ConditionalOnMissingBean(AgentEngine.class)
	public AgentEngine agentEngine(AgentService service, ObjectProvider<ChatModel> models,
			ObjectProvider<ToolPolicy> policy, ApplicationContext context, AgentKitProperties properties) throws IOException {
		if (!(service instanceof SpringAiAgentService) || models.getIfUnique() == null) {
			return new ServiceAgentEngine(service);
		}
		var catalog = new AgentCatalog(context, properties);
		var agents = catalog.definitions();
		return new SpringAiAgentEngine(models.getIfUnique(), agents, catalog.tools(agents), catalog.skills(agents),
				policy.getIfAvailable(), properties.modelMetadata());
	}

	@Configuration(proxyBeanMethods = false)
	@ConditionalOnClass(VectorStore.class)
	static class KnowledgeConfiguration {

		@Bean
		@ConditionalOnSingleCandidate(VectorStore.class)
		KnowledgeTools knowledgeTools(VectorStore store, AgentKitProperties properties) {
			return new KnowledgeTools(store, properties.isSharedKnowledge());
		}

	}

}
