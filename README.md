# Spring Agent Kit

> 给任意 Spring Boot 应用加上开箱即用的 AI Agent —— 后端运行时 + 内置对话 UI，**一个 starter 依赖，全部跑在你自己的应用里**。

Spring Agent Kit 不是又一个模型调用封装，而是一套面向 Spring 开发者的 Agent 套件：加个依赖、写几行配置，就能在已有的 Spring Boot 项目里跑起一个能用的 Agent，并且自带对话页面（跟随应用的端口、上下文路径和登录态，不需要另起服务，也不需要单独写前端）。

当前为 `0.1.0-SNAPSHOT`，是最小可运行骨架。

## 特性

- **一个依赖**：只需引入 `spring-agent-kit-starter`，自动装配 Agent 运行时与 UI
- **基于 Spring AI 2.1**：任何 Spring AI 支持的模型（OpenAI 兼容接口、DeepSeek、OpenRouter、通义千问兼容模式、Ollama、vLLM…）直接可用
- **内置对话 UI**：Thymeleaf 模板 + 原生 JS，全部打在 jar 里，**无需 Node、无需前端构建**；SSE 流式输出
- **一切可覆盖**：提供自己的 `AgentService` Bean 即可接管 Agent 行为；同名模板/静态资源放进自己的项目即可替换页面

## 技术基线

| 组件 | 版本 |
| --- | --- |
| Java | 17+ |
| Spring Boot | 4.2.x |
| Spring AI | 2.1.x |

## 快速开始

### 1. 添加依赖

```xml
<dependency>
    <groupId>io.github.springagentkit</groupId>
    <artifactId>spring-agent-kit-starter</artifactId>
    <version>0.1.0-SNAPSHOT</version>
</dependency>

<!-- 选一个 Spring AI 的模型 starter，这里以 OpenAI 兼容接口为例 -->
<dependency>
    <groupId>org.springframework.ai</groupId>
    <artifactId>spring-ai-starter-model-openai</artifactId>
</dependency>
```

### 2. 配置模型

```yaml
spring:
  ai:
    openai:
      base-url: ${OPENAI_BASE_URL:https://api.openai.com}
      api-key: ${OPENAI_API_KEY}
      chat:
        options:
          model: ${OPENAI_MODEL:gpt-4o-mini}

spring-agent-kit:
  system-prompt: 你是一个乐于助人的 AI 助手，请用简洁清晰的中文回答问题。
  ui:
    title: 我的 Agent
```

`base-url` 指向任意 OpenAI 兼容服务即可，例如 DeepSeek、OpenRouter、本地 Ollama 等（具体路径以各家文档为准）。

### 3. 启动并访问

正常启动你的 Spring Boot 应用，打开：

```
http://localhost:{你的应用端口}/agent
```

## 模块结构

```
spring-agent-kit
├── spring-agent-kit-core            Agent 运行时抽象（AgentService）与默认 Spring AI 实现
├── spring-agent-kit-autoconfigure   Spring Boot 自动配置、配置属性
├── spring-agent-kit-ui              Thymeleaf 模板 + 静态资源 + UI 控制器（打成一个 jar）
├── spring-agent-kit-starter         唯一需要引入的空壳 starter
└── samples/spring-agent-kit-demo    最小可运行示例
```

## 配置项

| 属性 | 默认值 | 说明 |
| --- | --- | --- |
| `spring-agent-kit.enabled` | `true` | 是否启用整套套件 |
| `spring-agent-kit.system-prompt` | `You are a helpful AI assistant...` | 默认 Agent 的系统提示词 |
| `spring-agent-kit.ui.enabled` | `true` | 是否启用内置 UI 及其接口 |
| `spring-agent-kit.ui.path` | `/agent` | UI 访问路径（以 `/` 开头，不要以 `/` 结尾） |
| `spring-agent-kit.ui.title` | `Spring Agent Kit` | 页面标题与标签页标题 |

## 本地运行 Demo

```bash
# 1. 安装所有模块到本地仓库
mvn -DskipTests install

# 2. 启动 Demo（换成你自己的模型配置）
OPENAI_API_KEY=sk-xxx \
OPENAI_BASE_URL=https://api.openai.com \
OPENAI_MODEL=gpt-4o-mini \
mvn -pl samples/spring-agent-kit-demo spring-boot:run
```

打开 <http://localhost:8080/agent>。如果不配置真实 API Key 页面也能打开，发送消息时会在对话里看到错误提示。

## 服务管理脚本（agentctl.sh）

项目根目录提供了 `agentctl.sh`，负责 Demo 的构建、启动、停止、重启、状态和日志：

```bash
cp .env.example .env      # 填好自己的 OPENAI_API_KEY 等配置，脚本会自动加载
./agentctl.sh start       # 构建并在后台启动，就绪后输出 http://localhost:8080/agent
./agentctl.sh status      # 查看运行状态（PID + HTTP 状态码）
./agentctl.sh logs        # 实时查看日志（Ctrl+C 退出查看，不影响服务）
./agentctl.sh restart     # 重新构建并重启
./agentctl.sh stop        # 停止服务
```

- 运行产物、PID、日志都在 `.run/` 目录下（已忽略提交）
- `SKIP_BUILD=1 ./agentctl.sh start` 可跳过构建直接启动
- VS Code 用户：`终端 → 运行任务`（Terminal → Run Task）里已有 `agent: start / stop / restart / status / logs` 五个任务

## 自定义与覆盖

**接管 Agent 行为**：声明自己的 `AgentService` Bean，默认实现会自动退让。

```java
@Bean
AgentService agentService(MyDeps deps) {
    return message -> Flux.just("echo: " + message);
}
```

**改页面样式/结构**（不改本仓库源码）：在自己项目中放置同名文件即可覆盖 jar 内资源。

| 想覆盖的内容 | 放到自己项目的路径 |
| --- | --- |
| 页面模板 | `src/main/resources/templates/spring-agent-kit/index.html` |
| 样式 | `src/main/resources/META-INF/resources/spring-agent-kit/agent.css` |
| 脚本 | `src/main/resources/META-INF/resources/spring-agent-kit/agent.js` |

**只关掉 UI、只保留后端**：`spring-agent-kit.ui.enabled=false`

## 接口

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| `GET` | `/agent` | 内置对话页面 |
| `POST` | `/agent/api/chat` | 请求体 `{"message": "..."}`，返回 `text/event-stream`；事件：`delta`（内容分片）、`error`（错误信息）、`done`（结束） |

## Roadmap

- [ ] 多轮会话记忆（可插拔存储：内存 / JDBC / Redis）
- [ ] 工具调用过程可视化、人工审批卡片
- [ ] 多 Agent 编排与工作流
- [ ] MCP 工具接入
- [ ] 基于 Micrometer / OpenTelemetry 的可观测
- [ ] 单元测试、CI、英文文档、发布到 Maven Central

## 许可证

[Apache License 2.0](LICENSE)
