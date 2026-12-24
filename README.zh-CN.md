# Spring Agent Kit

简体中文 | [English](README.md)

> 给任意 Spring Boot 应用加上开箱即用的 AI Agent —— 后端运行时 + 内置对话 UI，**一个 starter 依赖，全部跑在你自己的应用里**。

Spring Agent Kit 不是又一个模型调用封装，而是一套面向 Spring 开发者的 Agent 套件：加个依赖、写几行配置，就能在已有的 Spring Boot 项目里跑起一个能用的 Agent，并且自带对话页面（跟随应用的端口、上下文路径和登录态，不需要另起服务，也不需要单独写前端）。

当前为 `0.2.0`。正式版本发布到 Maven Central 后可直接引用坐标；在源码检出环境中开发或验证前，请先在仓库根目录运行 `mvn install` 安装模块到本地 Maven 仓库。首版面向单实例 Spring MVC 应用。[设计和验收标准](SPEC.md)

## 特性

- **一个依赖**：只需引入 `spring-agent-kit-starter-openai`，自动装配 Agent 运行时与 UI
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
    <groupId>io.github.leyen-me</groupId>
    <artifactId>spring-agent-kit-starter-openai</artifactId>
    <version>0.2.0</version>
</dependency>
```

若应用已配置 Spring AI 模型，请将上面的依赖换成 `spring-agent-kit-starter`，沿用宿主模型配置。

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

模型能力元数据通过 `spring-agent-kit.models.<模型名>` 配置，模型连接仍由宿主的 Spring AI 配置（如上面的 `spring.ai.openai.*`）提供。模型名需与 Agent 的 `models` 或宿主默认模型名完全一致，未配置的模型使用默认值（仅 `none`、上下文 256000、输出 32000、不支持视觉）。

```yaml
spring-agent-kit:
  models:
    gpt-4o-mini:
      # 必须包含 none（不启用推理），可选项：none、minimal、low、medium、high、xhigh
      reasoning-levels: [none, low, medium, high]
      context-length: 128000
      output-length: 16000
      vision: true
```

`reasoning-levels` 不能为空、不能重复且值必须为上述小写规范名；`context-length` 取值 1024–10000000；`output-length` 取值 1–`context-length`。非法配置会在启动时快速失败。

对于 DeepSeek 模型（模型名包含 `deepseek`，或配置的 `base-url` 主机包含 `deepseek.com`），Kit 会显式控制思考模式：选择 `none` 时通过 `extra_body` 发送 `thinking: {"type": "disabled"}` 并清空 `reasoning_effort`；选择其他等级时发送 `thinking: {"type": "enabled"}` 和对应的 `reasoning_effort`（`minimal/low` 映射为 `low`，`medium/high/xhigh` 映射为 `high`），同时保留宿主已配置的其他 `extraBody` 字段。DeepSeek 默认开启思考模式，因此显式发送禁用参数可避免选择 `none` 时仍产生推理内容。其他模型保持原有的 `reasoningEffort` 行为。

### 3. 启动并访问

正常启动你的 Spring Boot 应用，打开：

```
http://localhost:{你的应用端口}/agent
```

指定会话的页面路径为：

```
http://localhost:{你的应用端口}/agent/c/{sessionId}
```

两个地址都由同一个内置页面提供。应用配置了上下文路径或自定义 `spring-agent-kit.ui.path` 时，请在这些地址前加上对应前缀（例如 Demo 配置为 `/assistant`，则访问 `http://localhost:{端口}/assistant`）。旧版 `#<sessionId>` 哈希会话链接会在页面加载时由前端迁移到 `/agent/c/{sessionId}`。

## 模块结构

```
spring-agent-kit
├── spring-agent-kit-core            Agent 运行时抽象（AgentService）与默认 Spring AI 实现
├── spring-agent-kit-autoconfigure   Spring Boot 自动配置、配置属性
├── spring-agent-kit-ui              Thymeleaf 模板 + 静态资源 + UI 控制器（打成一个 jar）
├── spring-agent-kit-starter         通用 starter，复用宿主的模型提供商
├── spring-agent-kit-starter-openai  含 OpenAI 兼容模型支持的 starter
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
| `spring-agent-kit.ui.accent-color` | 未配置（内置绿色） | 页面主色，3 位或 6 位十六进制颜色（如 `#2563eb`、`#dc2626`）；自动派生浅色/深色主题，非法值在启动时失败 |
| `spring-agent-kit.models.<name>.reasoning-levels` | `[none]` | 模型可选的推理强度，须包含 `none`，允许 `none/minimal/low/medium/high/xhigh` |
| `spring-agent-kit.models.<name>.context-length` | `256000` | 模型上下文长度（1024–10000000） |
| `spring-agent-kit.models.<name>.output-length` | `32000` | 单轮输出 Token 上限（1–`context-length`），运行时作为 `maxTokens` 传给模型 |
| `spring-agent-kit.models.<name>.vision` | `false` | 模型是否支持图片输入；关闭时拒绝 `image/*` 附件 |

主题主色示例（未配置时沿用内置绿色，配置后自动生成浅色背景、深色模式高对比强调色，并让默认品牌图标跟随主色）：

```yaml
spring-agent-kit:
  ui:
    accent-color: "#2563eb" # 蓝色；红色可用 "#dc2626"
```

Demo 通过环境变量 `UI_ACCENT_COLOR` 设置主色，未设置时保持内置绿色主题不变。

## 本地运行 Demo

```bash
# 1. 运行测试并打包
mvn verify

# 2. 启动 Demo（换成你自己的模型配置）
OPENAI_API_KEY=sk-xxx \
OPENAI_BASE_URL=https://api.openai.com \
OPENAI_MODEL=gpt-4o-mini \
./agentctl.sh start
```

打开 <http://localhost:8080/assistant>（Demo 的 `application.yml` 配置了 `spring-agent-kit.ui.path: /assistant`；未自定义时默认为 `/agent`）。如果不配置真实 API Key 页面也能打开，发送消息时会在对话里看到错误提示。

无需密钥即可体验交互流程。在 Demo 尚未启动时运行 `SPRING_PROFILES_ACTIVE=offline ./agentctl.sh start`，在对话框输入 `/demo`。选择报告周期，再允许或拒绝模拟工具。执行过程默认展开，完成后自动折叠，手动选择优先。离线模式只演示交互，报告里的数字是样例。

Demo 预置两个 Agent：`default`（通用助手，启用示例 Skill `demo-guide`，位于 `samples/spring-agent-kit-demo/src/main/resources/skills/demo-guide/SKILL.md`）和 `writer`（写作助手，启用 `demo-writer`，专注改写、润色、总结和中文文案）。可以分别询问“按示例格式帮我写一份报告”或“帮我润色这段文字”体验不同提示词与 Skill。当 `/agents` 返回至少两个 Agent 时，页面顶部会显示 Agent 选择器；选择器仅可在新建对话页切换，已有会话保持创建时绑定的 Agent；切换后会使用对应 Agent 的系统提示词、Skills 和可选模型列表。

若 Demo 配置了自定义 `spring-agent-kit.ui.path`（例如当前示例配置的 `/assistant`），请访问对应页面地址；`agentctl.sh` 会自动读取该路径。

Demo 已在单一 `application.yml` 中默认启用 MCP 示例（纯 Java 实现，无需额外 profile 或 Python）：

```bash
./agentctl.sh restart
```

`agentctl.sh restart` 启动 Demo 时会自动启用 Spring AI MCP stdio 客户端，并通过 Spring Boot `PropertiesLauncher` 启动同一个 Demo jar 中的 Java stdio MCP 服务 `io.github.springagentkit.demo.mcp.DemoMcpServer`。Agent 只在基础 `application.yml` 中定义一次：默认 Agent 直接列出六个 `mcp_*` 工具，`writer` 等其余 Agent 自动沿用基础定义；对应的 `mcp_*: ALLOW` 权限也集中在同一配置文件中。子进程默认使用当前 `java.home` 和相对 `samples/spring-agent-kit-demo` 工作目录的 `target/spring-agent-kit-demo-0.2.0.jar`，可用 `MCP_DEMO_JAVA`、`MCP_DEMO_JAR` 覆盖。Demo 注册了 `McpToolNamePrefixGenerator` Bean，为 MCP 工具统一加上 `mcp_` 前缀：服务端的 `demo_add(a, b)` 在 Agent 配置中写作 `mcp_demo_add`，`tools` 和 `permissions` 也使用该名称，并设置为 `ALLOW`（纯本地加法演示；改成 `ASK` 可体验权限确认）。若同时连接多个 MCP 服务且存在同名工具，可在宿主侧实现自定义 `McpToolNamePrefixGenerator`，结合连接标识生成不同前缀以避免冲突。

Demo MCP 服务还演示了异步长任务模式，提供以下工具（Agent 配置中使用带 `mcp_` 前缀的名称）：

- `mcp_demo_submit_task`：提交异步模拟任务，参数 `{seconds: 1..120（默认 5）, label?: string}`，立即返回 `taskId`。
- `mcp_demo_task_status`：非阻塞查询 `{taskId}`，返回 `running/succeeded/cancelled/failed/unknown`、进度、标签、已耗时和剩余时间。
- `mcp_demo_task_result`：非阻塞读取 `{taskId}` 的结果或当前状态。
- `mcp_demo_task_cancel`：请求取消运行中的任务；已完成的工作不会回滚。
- `mcp_demo_wait_task`：最多等待 `{taskId, timeoutSeconds?: 1..10（默认 5）}`，超时返回仍在运行状态；MCP 客户端请求超时配置为 `30s`，大于该等待上限。

可以尝试提问“提交一个 10 秒任务并查询结果”、“查看任务进度”或“取消这个任务”。推荐流程是 `submit -> status/result`，必要时用有界 `wait` 或 `cancel`，避免长时间阻塞 MCP 调用；任务状态仅保存在 Demo MCP 子进程内存中，进程或应用重启后会丢失。Agent Kit 自带的 `background-tools` 用于单个 Agent 轮次内的后台工具调用，而这里的 MCP 异步任务是 MCP 服务自身管理的独立任务，两者可以按场景组合使用。

## 服务管理脚本（agentctl.sh）

项目根目录提供了 `agentctl.sh`，负责 Demo 的构建、启动、停止、重启、状态和日志：

```bash
cp .env.example .env      # 填好自己的 OPENAI_API_KEY 等配置，脚本会自动加载
./agentctl.sh start       # 构建并在后台启动，就绪后输出实际 UI 地址（例如 http://localhost:8080/assistant）
./agentctl.sh status      # 查看运行状态（PID + HTTP 状态码）
./agentctl.sh logs        # 实时查看日志（Ctrl+C 退出查看，不影响服务）
./agentctl.sh restart     # 重新构建并重启
./agentctl.sh stop        # 停止服务
```

- `agentctl.sh` 的访问地址会自动读取 `samples/spring-agent-kit-demo/src/main/resources/application.yml` 中的 `spring-agent-kit.ui.path`（默认 `/agent`），也可用环境变量 `SPRING_AGENT_KIT_UI_PATH`（或 `UI_PATH`）覆盖。
- 若应用配置了 Servlet context path（`SERVER_SERVLET_CONTEXT_PATH`），脚本会将此前缀拼入就绪检查与状态 URL。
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
| `GET` | `/agent` | 内置对话页面（新建会话） |
| `GET` | `/agent/c/{sessionId}` | 指定会话的内置对话页面；非法会话 ID 返回 404 |
| `POST` | `/agent/api/chat` | 请求体 `{"message": "..."}`，返回 `text/event-stream`；事件：`delta`（内容分片）、`error`（错误信息）、`done`（结束） |

### 会话 API

新页面通过 `/agent/api` 下的接口管理会话。修改 UI 路径时一起修改前缀。请求使用同一登录态并遵守宿主 CSRF 策略。

| 方法 | 相对路径 | 用途 |
| --- | --- | --- |
| GET | `/agents` | Agent、可选模型、默认模型、模型元数据与 Skills |
| GET | `/preferences` | 当前用户保存的偏好，如 `{"reasoningLevel":"high"}`，默认 `none` |
| GET | `/sessions?offset=0&limit=100&q=` | 分页搜索会话 |
| POST | `/sessions` | 用 `agentId`、`title` 创建会话，可指定 `model`、`reasoningLevel` |
| GET | `/sessions/{id}` | 获取会话当前状态（包含 `model` 与 `reasoningLevel`） |
| PATCH | `/sessions/{id}` | 修改 `title`、`pinned`、`archived`，也可修改 `reasoningLevel` |
| POST | `/sessions/{id}/messages` | 发送 `message` 和唯一的 `clientMessageId`，可指定 `mode`（`queue` 或 `steer`）、`model`、`reasoningLevel`、`skill`、`attachments` |
| POST | `/sessions/{id}/edit` | 原地编辑轮次：传 `turnId` 以及与 `/messages` 相同的字段（`message`、新的 `clientMessageId`、`mode`、`model`、`reasoningLevel`、`skill`、`attachments`）；删除目标轮次及其之后的全部轮次与事件并保留更早历史，会话运行中或存在排队/运行中轮次时返回 409 |
| DELETE | `/sessions/{id}/queued/{turnId}` | 移除尚未执行的排队轮次；不存在返回 404，正在运行、已插话或非排队状态返回 409；同时为该 `turnId` 发出 `cancelled` 事件 |
| GET | `/sessions/{id}/events` | SSE，通过 `Last-Event-ID` 或 `after` 续传 |
| POST | `/sessions/{id}/answers` | 回答 `interactionId` 对应的问题；支持旧版 `answer` 字符串或结构化 `answers` 数组（1–16 个非空字符串，每个不超过 16384 字符） |
| POST | `/sessions/{id}/cancel`、`/retry` | 在指定会话执行操作 |
| POST | `/sessions/{id}/fork` | 指定 `turnId` 创建分支 |
| GET / POST | `/sessions/{id}/export`、`/sessions/import` | 导出和导入 JSON |

`/agents` 返回 `id`、`name`、`models`、`defaultModel`、`modelMetadata` 和 `skills`；`modelMetadata` 以模型名为键，值为 `{id, reasoningLevels, contextLength, outputLength, vision}`，`skills` 为按 Agent 配置顺序排列的 `[{"name","description"}]`。宿主默认 Agent 即使没有可选 `models`，也会返回宿主模型默认名及其元数据；没有启用 Skill 时 `skills` 为空数组。

创建会话时 `model` 必须属于该 Agent 的可选模型；Agent 没有可选模型时留空并使用 `defaultModel`。显式传入的 `reasoningLevel` 必须属于生效模型支持的等级，并保存为当前用户偏好；省略或留空时沿用用户偏好（模型不支持则回退 `none`）。`PATCH /sessions/{id}` 修改 `reasoningLevel` 时会校验并更新用户偏好。发送消息时生效模型按请求 `model`、会话已保存模型、Agent 默认模型的顺序解析，显式传入的 `reasoningLevel` 会更新会话与用户偏好，否则使用会话当前等级。消息可显式指定 `skill`，必须是该 Agent 已启用 Skill 名称之一（未知时返回 400），当前用户消息会附加该 Skill 的完整 `SKILL.md` 正文及明确标记，模型应直接遵循其指令，仅在需要参考文件或模板时再调用 `load_skill`；此时 `message` 可以为空，否则仍要求非空。前端输入 `/` 可打开 Skill 选择菜单。图片附件（`image/png`、`image/jpeg`、`image/webp`）要求生效模型的 `vision=true`，否则返回 400。

`queued` 事件包含 `text`、`skill`、`mode`、`model`、`reasoningLevel` 与 `attachments`，供客户端展示待处理轮次及恢复编辑。`DELETE /sessions/{id}/queued/{turnId}` 会原子地删除仍处于 `queued` 状态的轮次，并为该 `turnId` 追加 `cancelled` 事件；正在运行的任务不受影响，下一个排队轮次会正常调度。运行中、已插话、已完成或其他非排队轮次返回 409，轮次或会话不存在返回 404。前端在可折叠队列面板中展示待处理项，并在收到对应的 `cancelled`、`user` 或 `steered` 事件时移除。

内置 `ask_question` 工具接受 `questions`：1–8 个结构化问题，每个包含可选 `header`（不超过 120 字符）、必填 `question` 文本（不超过 4000 字符）、可选 `options`（不超过 16 项，每项包含必填 `label` 和可选 `description`）以及可选 `multiple`（默认 `false`）。工具会发出 `question` 交互事件，其中 `questions` 规范化为 `{header, question, options: [{label, description}], multiple, custom: true}`。内置界面一次展示一道题，支持上一题/下一题分页、单选/多选选项卡以及自定义输入；所有问题都作答前提交按钮保持禁用。结构化提交使用 `{"interactionId":"...","answers":["...", "..."]}`，后端按问题顺序将数组序列化为 JSON 数组字符串并返回给工具。旧版 `question` 负载（`{question, options:[string]}`）仍会作为单题渲染，旧客户端仍可继续发送单个 `answer` 字符串并原样返回。

每个 SSE 事件包含会话内递增的 `id`、`type`、`turnId` 和 `data`。消息事件沿用 `delta`、`final`、`usage` 等类型；模型返回推理内容时还会发送 `reasoning` 事件，`data` 为 `{"text": "..."}`，仅主流程输出。每个暴露给模型的工具 Schema 都会包含必填的 `__description` 参数；若工具已自行定义该保留属性，则保持 Schema 不变且不生成展示用描述。系统提示要求模型每次调用都提供一句用户语言简述，框架会在策略检查、权限确认和实际执行前移除注入的 `__description`。业务参数中的 `description` 不受影响，会原样传递给工具。`tool` 事件 `data` 包含 `id`、`name`、`status`、`arguments`（不含注入 `__description` 的清理后 JSON 参数字符串），并在存在时包含 `description`；`permission` 交互也会在存在时包含 `description`。内置聊天界面会显示 `description` 而非原始工具名，缺失时回退显示工具名。终态 `succeeded`、`failed`、`denied`、`timeout` 还包含 `result`（返回给模型的输出或失败说明）。先订阅事件再提交消息也可以。连接关闭后任务仍会运行。重连时只读取指定序号之后的记录。收到 `question` 或 `permission` 时，在 `answers` 请求中传回 `data.interactionId`。授权使用 `allow` 或 `deny`。客户端重发同一条消息时复用原来的 `clientMessageId`。

编辑消息会在当前会话内原地覆盖，而不是创建分支：`POST /sessions/{id}/edit` 会按 `/messages` 相同规则校验请求（包括 `skill`、附件、视觉模型/模型/推理等级检查），删除目标 `turnId` 及该会话中其后的全部轮次，保留更早轮次不变，将保留轮次的事件压缩为从 1 开始连续的序号并重写事件 ID，然后以相同的会话 ID 和标题将编辑后的内容作为新轮次排队执行。会话必须空闲且不存在排队或运行中的轮次，否则返回 409。新轮次的历史上下文只包含保留的更早成功轮次。失败和已取消的轮次也可以编辑；其用户消息必须存在。每次编辑请求应使用新的 `clientMessageId`。

取消不会撤销已产生的业务结果。服务重启后，未完成的轮次标记为失败，重试会重新发起一轮。会话分支会复制所选成功轮次及其完整事件流（包括推理、文本增量、工具调用、计划/任务、用量、压缩、交互、最终回答与 done 状态），重新映射会话 ID、轮次 ID、事件序号及事件内的 `parentId` 引用，并保留用户消息附件；原会话保持不变，分叉后的会话处于空闲状态。导入导出只包含成功轮次的问答文本与原始附件，不包含执行事件；附件以 Base64 存放在导出 JSON 中，导入时会重新校验数量、大小、文件名和 MIME 类型，旧版不含 `attachments` 字段的导出仍可导入。导入或分支恢复的会话使用 Agent 默认模型和当前用户受支持的偏好等级。导入最多 1000 轮、500 万字符；附件仍受每条消息最多 4 个、共 5 MiB 的限制，大附件会增大导出体积并可能受宿主请求体上限约束。

### 存储和身份

默认在进程工作目录创建 `spring-agent-kit.db`，Demo 使用 `samples/spring-agent-kit-demo/`。容器部署请挂载持久卷，限制访问权限并定期备份。历史中可能包含业务敏感信息。建表脚本位于 UI 模块的 `spring-agent-kit/sql/V1__sessions.sql`。启动时会自动为旧版 SQLite/MySQL 数据库的 `sak_sessions` 表补充 `model`、`reasoning_level` 列并创建 `sak_preferences` 表，已有会话默认空模型和 `none`。升级前仍建议备份数据库，回滚时使用匹配版本的备份。

登录用户使用宿主的 Servlet Principal。匿名用户依赖有效期为 30 天的 HttpOnly Cookie，清除或过期后无法通过原身份访问历史。需要跨租户隔离时提供 `AgentUserProvider` Bean，返回由可信租户和用户身份构成的稳定唯一标识。请在宿主侧保护页面和 API，限制匿名访问、上传大小和模型用量。

使用独立数据库时，在宿主引入对应 JDBC 驱动并显式配置以下属性。Kit 不自动使用 `spring.datasource`，也不提供多副本执行协调。

```yaml
spring-agent-kit:
  storage:
    url: ${SPRINGAGENTKIT_STORAGE_URL}
    username: ${SPRINGAGENTKIT_STORAGE_USERNAME}
    password: ${SPRINGAGENTKIT_STORAGE_PASSWORD}
```

### 定义 Agent 和工具

在宿主的 Spring Bean 上添加 `@AgentTools`，使用 Spring AI 的 `@Tool` 标记业务方法。也可以使用 Spring AI 的 `ToolCallback` 和 `ToolCallbackProvider`。在 Agent 的 `tools` 中显式选择工具名。宿主仍需校验当前用户是否可以访问对应业务资源。

```yaml
spring-agent-kit:
  agents:
    - id: sales
      name: 销售助手
      system-prompt: "仅在用户询问订单时查询订单。"
      tools: [queryOrder]
      permissions:
        queryOrder: ASK
      max-steps: 12
    - id: writer
      name: 写作助手
      system-prompt: "帮助用户撰写和修改文稿。"
```

上例需要宿主注册名为 `queryOrder` 的工具。也可声明由 `AgentDefinition.of(id, name, systemPrompt, tools)` 创建的 Bean。需要动态控制时实现 `ToolPolicy`。策略包括允许（ALLOW）、询问（ASK）和拒绝（DENY）。即使经过用户确认，写操作也需由业务服务鉴权并保证幂等。

| Agent 配置 | 默认值 | 用途 |
| --- | --- | --- |
| `models` | 空 | 可选模型名列表，未指定时使用宿主模型 |
| `delegates` | 空 | 可调用的子 Agent ID |
| `background-tools` | 空 | 在本轮中异步执行的工具，须同时列入 `tools` |
| `skills` | 空 | 可加载的 Skill 名称 |
| `max-steps` | 24 | 单轮最大执行步数 |
| `max-tokens` | 128000 | 单轮累计 Token 预算 |
| `context-chars` | 96000 | 上下文字符预算 |
| `timeout-seconds` | 600 | 单轮时间限制 |
| `tool-timeout-seconds` | 60 | 工具时间限制 |

### 扩展能力

- 默认工具包括 `ask_question`（支持结构化多问题输入、可选标题、带描述的选项、多选和自定义回答，并按顺序返回 JSON 数组答案）、`todo_write` 和 `current_time`。配置 `delegates` 后可通过 `spawn_agent` 分派独立任务。后台任务随本轮结束，可通过 `task_status`、`task_wait` 和 `task_cancel` 管理。
- 将指令放到 `src/main/resources/skills/sales-analysis/SKILL.md`，在 Agent 上设置 `skills: [sales-analysis]`。也可设置 `spring-agent-kit.skills-directory` 指向受信任的外部根目录。按目录名选择，`load_skill` 按需读取正文和 `references/`、`templates/` 下的 `.md`/`.txt` 参考文件，不执行脚本。Demo 已自带 `demo-guide` 与 `demo-writer` Skill 作为可运行示例。
- MCP 连接由宿主的 Spring AI 客户端配置。将客户端提供的 `ToolCallbackProvider` 注册为 Bean，再把允许使用的回调名称加入 `tools`。Demo 已在单一 `application.yml` 中默认启用基于 `spring-ai-starter-mcp-client` 和 MCP Java SDK 的纯 Java stdio 示例（服务端工具 `demo_add` 与异步任务工具 `demo_submit_task`、`demo_task_status`、`demo_task_result`、`demo_task_cancel`、`demo_wait_task` 经 `McpToolNamePrefixGenerator` 暴露为 `mcp_...`，由同一 Demo jar 通过 `PropertiesLauncher` 启动）；自定义 MCP 服务同样需要把带前缀后的工具名显式加入 `tools`，并按需配置 `permissions`。
- 宿主提供可唯一确定的 Spring AI `VectorStore` 后，将 `knowledge_search` 加入 `tools`。默认按文档元数据 `userId` 过滤，只有公开共享语料才应开启 `spring-agent-kit.shared-knowledge=true`。多租户应用需确保用户标识包含租户范围。
- 宿主注册 `WebSearchProvider` Bean 后可选择 `web_search`。使用 `web_fetch` 前须在 `spring-agent-kit.web.allowed-origins` 中配置受信任的 HTTPS 来源，例如 `[https://docs.example.org]`。只允许精确匹配的来源，不跟随重定向，最多读取 256 KiB UTF-8 文本。两个工具都需要在 `tools` 中显式选择。
- 工具可从 Spring AI `ToolContext` 中取得 `userId`、`sessionId`、`agentId` 和 `attachments`。后台执行时不要依赖 HTTP 请求线程上的登录上下文。
- 上传使用 `{name, mimeType, data}`，其中 `data` 为 Base64。每条消息最多 4 个附件，共 5 MiB，支持 UTF-8 文本、Markdown、CSV、JSON 及 PNG、JPEG、WebP。图片需要生效模型配置 `vision: true`，否则返回 400。附件仅用于普通排队消息。
- 宿主注册 `io.github.springagentkit.ui.DocumentParser` Bean 后可上传 PDF。由宿主实现 `parsePdf`，限制解析时间、内存和页数，提取的文本进入当前轮上下文。Demo 已内置基于 Apache PDFBox 3 的示例实现 `PdfDocumentParser`：最多 50 页、最多提取约 60000 字符（超出时截断并附提示）、10 秒解析时限、32 MiB 主内存上限，无可提取文本时返回提示文本；因此 Demo 直接支持 PDF 上传。宿主自定义实现仍需根据自身部署限制解析时间、内存和页数。

自定义 `AgentService` 会走兼容路径，只接收当前轮文本。需要历史、附件和交互事件时，实现 `AgentEngine`。内置运行时按最近 100 个成功轮次的问答文本构造上下文，超出字符预算时截取早期消息片段。附件和工具协议不会逐字重放到后续轮次。模型供应商决定实际缓存命中情况。子 Agent 支持一层委派，共用主轮次预算。

### 页面嵌入

在同源页面引入以下脚本显示悬浮入口。指定 `data-target="#assistant"` 可将页面嵌入已有容器，容器需设置高度。应用有上下文路径时，脚本地址和页面地址都要加此前缀。宿主的响应头需允许同源 iframe。

```html
<script src="/spring-agent-kit/widget.js" data-path="/agent" defer></script>
```

通过 `spring-agent-kit.ui.logo`、`welcome`、`suggestions` 分别配置图标路径、欢迎语和推荐问题列表。

## 开发验证

- `mvn verify` 运行 Java 测试并构建所有模块。测试使用本地模拟服务与隔离的 SQLite 数据库，无需模型密钥。
- `python3 spring-agent-kit-ui/src/test/browser/verify.py` 用本机 Chrome 或 Chromium 检查桌面和手机布局。可用 `CHROME_BIN` 指定可执行文件。该测试使用模拟的 HTTP 与 SSE 响应。Python 和 Chrome 仅用于开发验证。
- `bash -n agentctl.sh` 和 `git diff --check` 分别检查服务脚本语法和补丁空白字符。

## 发布到 Maven Central

前置条件：

- 在 [central.sonatype.com](https://central.sonatype.com/) 验证 `io.github.leyen-me` 命名空间所有权（通过 `leyen-me` GitHub 账号完成命名空间验证）。
- 配置用于签名的 GPG 密钥，并将公钥发布到 keyserver。
- 在 `~/.m2/settings.xml` 中添加 server id 为 `central` 的 Central Portal 用户 Token 配置；切勿提交凭据或 Token。
- 核对 `pom.xml` 中的 `developers` 与 `scm` 信息（如需可替换示例开发者邮箱）。

代码仓库：<https://github.com/leyen-me/spring-agent-kit>

```bash
mvn -Prelease clean deploy
```

`release` profile 默认不激活，因此普通构建和 `mvn verify` 不需要签名或发布配置。使用 `-Prelease` 时会附加 sources 与 Javadoc jar、使用 GPG 签名，并通过 `central-publishing-maven-plugin` 以 `autoPublish=true` 发布。Demo 模块设置了 `maven.deploy.skip=true`，不会发布到 Maven Central，仅发布库模块和父 POM。若只想在本地检查插件与 Javadoc 构建而不执行 GPG 签名：

```bash
mvn -Prelease -Dgpg.skip=true -DskipTests verify
```

## 许可证

[Apache License 2.0](LICENSE)
