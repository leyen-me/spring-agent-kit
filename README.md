# Spring Agent Kit

English | [简体中文](README.zh-CN.md)

> Add an out-of-the-box AI Agent to any Spring Boot application — backend runtime + built-in chat UI, **one starter dependency, everything runs inside your own app**.

Spring Agent Kit is not just another model-calling wrapper; it is an Agent toolkit for Spring developers. Add a dependency, write a few lines of configuration, and you get a working Agent inside your existing Spring Boot application, complete with a chat page that follows your app's port, context path and login state — no separate service and no frontend build required.

Current version: `0.2.0`. Published artifacts are available from Maven Central; when working from a source checkout, run `mvn install` from the repository root first to install the modules into your local Maven repository. The first release targets single-instance Spring MVC applications. [Design and acceptance criteria](SPEC.md)

## Features

- **One dependency**: add `spring-agent-kit-starter-openai` and get the Agent runtime and UI auto-configured
- **Built on Spring AI 2.1**: works directly with any model supported by Spring AI (OpenAI-compatible APIs, DeepSeek, OpenRouter, Qwen compatible mode, Ollama, vLLM, and more)
- **Built-in chat UI**: Thymeleaf templates + vanilla JS bundled in the jar, **no Node and no frontend build**; SSE streaming output
- **Everything overridable**: provide your own `AgentService` bean to take over Agent behavior; put same-named template/static resources in your project to replace the page

## Technology Baseline

| Component | Version |
| --- | --- |
| Java | 17+ |
| Spring Boot | 4.2.x |
| Spring AI | 2.1.x |

## Quick Start

### 1. Add the Dependency

```xml
<dependency>
    <groupId>io.github.leyen-me</groupId>
    <artifactId>spring-agent-kit-starter-openai</artifactId>
    <version>0.2.0</version>
</dependency>
```

If your application already configures a Spring AI model, replace the dependency above with `spring-agent-kit-starter` and keep using the host's model configuration.

### 2. Configure the Model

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
  system-prompt: You are a helpful AI assistant. Answer clearly and concisely.
  ui:
    title: My Agent
```

`base-url` can point to any OpenAI-compatible service, such as DeepSeek, OpenRouter, or local Ollama (check each provider's documentation for exact paths).

Model capability metadata is configured under `spring-agent-kit.models.<model-name>`; the model connection itself is still provided by the host's Spring AI configuration (such as `spring.ai.openai.*` above). Model names must exactly match an Agent's `models` entry or the host's default model name. Unconfigured models use defaults: only `none` reasoning level, context 256000, output 32000, no vision support.

```yaml
spring-agent-kit:
  models:
    gpt-4o-mini:
      # Must include none (disable reasoning); allowed: none, minimal, low, medium, high, xhigh
      reasoning-levels: [none, low, medium, high]
      context-length: 128000
      output-length: 16000
      vision: true
```

`reasoning-levels` must be non-empty, must not contain duplicates, and every value must be one of the lowercase canonical names above; `context-length` accepts 1024–10000000; `output-length` accepts 1–`context-length`. Invalid configuration fails fast at startup.

For DeepSeek models (model name contains `deepseek`, or the configured `base-url` host contains `deepseek.com`), the Kit explicitly controls thinking mode: selecting `none` sends `thinking: {"type": "disabled"}` via `extra_body` and clears `reasoning_effort`; other levels send `thinking: {"type": "enabled"}` with the corresponding `reasoning_effort` (`minimal/low` map to `low`, `medium/high/xhigh` map to `high`), while preserving any other `extraBody` fields configured by the host. DeepSeek enables thinking mode by default, so explicitly sending the disable flag avoids reasoning output when `none` is selected. Other models keep the existing `reasoningEffort` behavior.

### 3. Start and Open the UI

Start your Spring Boot application normally and open:

```
http://localhost:{your-app-port}/agent
```

The page for a specific session is:

```
http://localhost:{your-app-port}/agent/c/{sessionId}
```

Both addresses are served by the same built-in page. If your app uses a context path or a custom `spring-agent-kit.ui.path`, add the corresponding prefix to these addresses (for example, the Demo configures `/assistant`, so open `http://localhost:{port}/assistant`). Old `#<sessionId>` hash links are migrated client-side to `/agent/c/{sessionId}` when the page loads.

## Module Structure

```
spring-agent-kit
├── spring-agent-kit-core            Agent runtime abstraction (AgentService) and default Spring AI implementation
├── spring-agent-kit-autoconfigure   Spring Boot auto-configuration and configuration properties
├── spring-agent-kit-ui              Thymeleaf templates + static resources + UI controllers (packaged as one jar)
├── spring-agent-kit-starter         Generic starter reusing the host model provider
├── spring-agent-kit-starter-openai  Starter with OpenAI-compatible model support
└── samples/spring-agent-kit-demo    Minimal runnable demo
```

## Configuration

| Property | Default | Description |
| --- | --- | --- |
| `spring-agent-kit.enabled` | `true` | Enable or disable the whole kit |
| `spring-agent-kit.system-prompt` | `You are a helpful AI assistant...` | System prompt for the default Agent |
| `spring-agent-kit.ui.enabled` | `true` | Enable or disable the built-in UI and its endpoints |
| `spring-agent-kit.ui.path` | `/agent` | UI base path (must start with `/` and not end with `/`) |
| `spring-agent-kit.ui.title` | `Spring Agent Kit` | Page title and browser tab title |
| `spring-agent-kit.ui.accent-color` | Unset (built-in green) | UI accent color, 3- or 6-digit hex (e.g. `#2563eb`, `#dc2626`); derives light/dark themes automatically; invalid values fail at startup |
| `spring-agent-kit.models.<name>.reasoning-levels` | `[none]` | Selectable reasoning levels for the model; must include `none`; allowed: `none/minimal/low/medium/high/xhigh` |
| `spring-agent-kit.models.<name>.context-length` | `256000` | Model context length (1024–10000000) |
| `spring-agent-kit.models.<name>.output-length` | `32000` | Per-turn output token limit (1–`context-length`), passed to the model as `maxTokens` |
| `spring-agent-kit.models.<name>.vision` | `false` | Whether the model supports image input; when off, rejects `image/*` attachments |

Theme accent example (unset uses the built-in green; when configured, it generates a light background tint, a high-contrast dark-mode accent, and updates the default brand icon to match):

```yaml
spring-agent-kit:
  ui:
    accent-color: "#2563eb" # blue; use "#dc2626" for red
```

The Demo reads its accent from the `UI_ACCENT_COLOR` environment variable; when unset, the built-in green theme stays unchanged.

## Run the Demo Locally

```bash
# 1. Run tests and build
mvn verify

# 2. Start the Demo (replace with your own model configuration)
OPENAI_API_KEY=sk-xxx \
OPENAI_BASE_URL=https://api.openai.com \
OPENAI_MODEL=gpt-4o-mini \
./agentctl.sh start
```

Open <http://localhost:8080/assistant> (the Demo's `application.yml` sets `spring-agent-kit.ui.path: /assistant`; the default when not customized is `/agent`). The page opens even without a real API key; sending a message then shows an error in the chat.

You can try the interaction flow without any API key. While the Demo is not running, run `SPRING_PROFILES_ACTIVE=offline ./agentctl.sh start` and type `/demo` in the chat box. Choose a report period, then allow or deny the simulated tool. Execution details are expanded by default and auto-collapse when finished; manual choices take precedence. Offline mode only demonstrates interaction; report numbers are samples.

The Demo ships two Agents: `default` (通用助手 / General Assistant, with the `demo-guide` skill at `samples/spring-agent-kit-demo/src/main/resources/skills/demo-guide/SKILL.md`) and `writer` (写作助手 / Writing Assistant, with `demo-writer`, focused on rewriting, polishing, summarizing, and Chinese copywriting). Ask “按示例格式帮我写一份报告” or “帮我润色这段文字” to see the different prompts and skills. When `/agents` returns at least two Agents, an Agent selector appears in the header; switching is only available on the new-chat page, and an existing session stays bound to the Agent it was created with. Switching changes the system prompt, skills, and selectable model list used by the session.

If the Demo configures a custom `spring-agent-kit.ui.path` (for example `/assistant` in the current sample config), open the corresponding page URL; `agentctl.sh` detects that path automatically.

The Demo enables its MCP example by default in a single `application.yml` (pure Java implementation, no extra profile or Python required):

```bash
./agentctl.sh restart
```

Starting the Demo with `agentctl.sh restart` automatically enables the Spring AI MCP stdio client and launches the Java stdio MCP server `io.github.springagentkit.demo.mcp.DemoMcpServer` inside the same Demo jar via Spring Boot `PropertiesLauncher`. Agents are defined only once in the base `application.yml`: the default Agent directly lists six `mcp_*` tools, and other Agents such as `writer` inherit the base definition; the corresponding `mcp_*: ALLOW` permissions are also centralized in the same file. The child process uses the current `java.home` by default and `target/spring-agent-kit-demo-0.2.0.jar` relative to the `samples/spring-agent-kit-demo` working directory; override them with `MCP_DEMO_JAVA` and `MCP_DEMO_JAR`. The Demo registers a `McpToolNamePrefixGenerator` bean that prefixes all MCP tools with `mcp_`: the server-side `demo_add(a, b)` is written as `mcp_demo_add` in Agent configuration, and `tools`/`permissions` use that name with `ALLOW` (a pure local addition demo; switch to `ASK` to try permission confirmation). If you connect multiple MCP servers with same-named tools, implement a custom connection-aware `McpToolNamePrefixGenerator` on the host side to avoid collisions.

The Demo MCP server also demonstrates the async long-running task pattern with these tools (use the `mcp_`-prefixed names in Agent configuration):

- `mcp_demo_submit_task`: submits an async simulated task with `{seconds: 1..120 (default 5), label?: string}` and returns a `taskId` immediately.
- `mcp_demo_task_status`: non-blocking status `{taskId}` returning `running/succeeded/cancelled/failed/unknown`, progress, label, elapsed and remaining time.
- `mcp_demo_task_result`: non-blocking result/current-state read for `{taskId}`.
- `mcp_demo_task_cancel`: requests cancellation of a running task; completed work is not rolled back.
- `mcp_demo_wait_task`: waits up to `{taskId, timeoutSeconds?: 1..10 (default 5)}`; returns a still-running status on timeout. The MCP client request timeout is configured to `30s`, greater than this wait limit.

Try prompts such as “提交一个 10 秒任务并查询结果”, “查看任务进度”, or “取消这个任务”. The recommended flow is `submit -> status/result`, using a bounded `wait` or `cancel` when needed, to avoid blocking MCP calls for long periods. Task state lives only in the Demo MCP child process's memory and is lost when the process or application restarts. Agent Kit's `background-tools` handle background tool calls within a single Agent turn, while these MCP async tasks are independent tasks managed by the MCP service itself; the two can be combined as needed.

## Service Management Script (agentctl.sh)

The repository root provides `agentctl.sh` for building, starting, stopping, restarting, checking status, and viewing Demo logs:

```bash
cp .env.example .env      # Fill in your OPENAI_API_KEY and other settings; the script loads it automatically
./agentctl.sh start       # Build and start in background, then print the actual UI URL (e.g. http://localhost:8080/assistant)
./agentctl.sh status      # Show running status (PID + HTTP status code)
./agentctl.sh logs        # Follow logs (Ctrl+C stops viewing, service keeps running)
./agentctl.sh restart     # Rebuild and restart
./agentctl.sh stop        # Stop the service
```

- `agentctl.sh` automatically reads `spring-agent-kit.ui.path` from `samples/spring-agent-kit-demo/src/main/resources/application.yml` for its URL (default `/agent`), and can be overridden with `SPRING_AGENT_KIT_UI_PATH` (or the `UI_PATH` alias).
- If the application configures a Servlet context path (`SERVER_SERVLET_CONTEXT_PATH`), the script prepends it to readiness and status URLs.
- Runtime artifacts, PID and logs live under `.run/` (ignored by Git).
- `SKIP_BUILD=1 ./agentctl.sh start` skips the build and starts the existing jar.
- VS Code users: `Terminal → Run Task` already contains the five tasks `agent: start / stop / restart / status / logs`.

## Customization and Overrides

**Take over Agent behavior**: declare your own `AgentService` bean and the default implementation backs off.

```java
@Bean
AgentService agentService(MyDeps deps) {
    return message -> Flux.just("echo: " + message);
}
```

**Override page styles/structure** (without changing this repository): place same-named files in your own project to override resources in the jar.

| What to override | Path in your project |
| --- | --- |
| Page template | `src/main/resources/templates/spring-agent-kit/index.html` |
| Styles | `src/main/resources/META-INF/resources/spring-agent-kit/agent.css` |
| Script | `src/main/resources/META-INF/resources/spring-agent-kit/agent.js` |

**Disable only the UI, keep the backend**: `spring-agent-kit.ui.enabled=false`

## API

| Method | Path | Description |
| --- | --- | --- |
| `GET` | `/agent` | Built-in chat page (new session) |
| `GET` | `/agent/c/{sessionId}` | Built-in chat page for a specific session; invalid session IDs return 404 |
| `POST` | `/agent/api/chat` | Body `{"message": "..."}`, returns `text/event-stream`; events: `delta` (content chunk), `error` (error message), `done` (end) |

### Session API

The new page manages sessions through endpoints under `/agent/api`. If you change the UI path, change this prefix too. Requests share the same login state and follow the host's CSRF policy.

| Method | Relative Path | Purpose |
| --- | --- | --- |
| GET | `/agents` | Agents, selectable models, default model, model metadata and skills |
| GET | `/preferences` | Saved preference for the current user, e.g. `{"reasoningLevel":"high"}`, default `none` |
| GET | `/sessions?offset=0&limit=100&q=` | Paginated session search |
| POST | `/sessions` | Create a session with `agentId` and `title`; optional `model`, `reasoningLevel` |
| GET | `/sessions/{id}` | Get current session state (including `model` and `reasoningLevel`) |
| PATCH | `/sessions/{id}` | Update `title`, `pinned`, `archived`, and also `reasoningLevel` |
| POST | `/sessions/{id}/messages` | Send `message` with a unique `clientMessageId`; optional `mode` (`queue` or `steer`), `model`, `reasoningLevel`, `skill`, `attachments` |
| POST | `/sessions/{id}/edit` | Edit a turn in place: `turnId` plus the same fields as `/messages` (`message`, fresh `clientMessageId`, `mode`, `model`, `reasoningLevel`, `skill`, `attachments`); removes the target turn and all later turns/events, keeps earlier history, rejects with 409 while the session is active or has queued/running turns |
| DELETE | `/sessions/{id}/queued/{turnId}` | Remove a queued turn before it runs; returns 404 when missing and 409 when the turn is running, steered, or otherwise not queued; emits a `cancelled` event for that `turnId` |
| GET | `/sessions/{id}/events` | SSE; resume via `Last-Event-ID` or `after` |
| POST | `/sessions/{id}/answers` | Answer the prompt for an `interactionId`; send either legacy `answer` string or structured `answers` array (1–16 non-blank strings, each ≤16384 chars) |
| POST | `/sessions/{id}/cancel`, `/retry` | Perform an operation on the session |
| POST | `/sessions/{id}/fork` | Create a branch through a given `turnId` |
| GET / POST | `/sessions/{id}/export`, `/sessions/import` | Export and import JSON |

`/agents` returns `id`, `name`, `models`, `defaultModel`, `modelMetadata`, and `skills`; `modelMetadata` is keyed by model name with values `{id, reasoningLevels, contextLength, outputLength, vision}`, and `skills` is `[{"name","description"}]` in configured Agent order. Even if the host default Agent has no selectable `models`, it returns the host model default name and its metadata; when no skills are enabled, `skills` is an empty array.

When creating a session, `model` must belong to that Agent's selectable models; if the Agent has no selectable models, leave it blank to use `defaultModel`. An explicit `reasoningLevel` must be supported by the effective model and is saved as the current user's preference; when omitted or blank, the saved user preference is used (falling back to `none` if the model does not support it). `PATCH /sessions/{id}` validates and saves the user preference when changing `reasoningLevel`. When submitting a message, the effective model is resolved from the request `model`, then the session's saved model, then the Agent default model; an explicit `reasoningLevel` updates the session and user preference, otherwise the session's current level is used. A message may specify `skill`, which must be one of the Agent's enabled skill names (unknown values return 400). The current user message is then appended with the full `SKILL.md` body and explicit markers for that skill; the model should follow its instructions directly and call `load_skill` only if it needs references or templates. In this case `message` may be blank; otherwise a non-blank message is still required. Typing `/` in the frontend opens the skill selection menu. Image attachments (`image/png`, `image/jpeg`, `image/webp`) require `vision=true` on the effective model, otherwise they return 400.

`queued` events carry `text`, `skill`, `mode`, `model`, `reasoningLevel`, and `attachments` so clients can display pending turns and restore them for editing. `DELETE /sessions/{id}/queued/{turnId}` atomically removes a turn that is still in the `queued` state and appends a `cancelled` event for its `turnId`; active runs are unaffected and the next queued turn is scheduled normally. Running, steered, completed, or otherwise non-queued turns return 409, and missing turns or sessions return 404. The frontend shows pending turns in a collapsible queue panel and removes items when their `cancelled`, `user`, or `steered` event arrives.

The built-in `ask_question` tool accepts `questions`: 1–8 structured questions, each with an optional `header` (≤120 chars), required `question` text (≤4000 chars), optional `options` (≤16 items, each with required `label` and optional `description`), and optional `multiple` (default `false`). It emits a `question` interaction with `questions` normalized to `{header, question, options: [{label, description}], multiple, custom: true}`. The built-in UI shows one question at a time with previous/next pagination, single/multiple option cards, and a custom typed answer; submit stays disabled until every question has an answer. Structured submissions use `{"interactionId":"...","answers":["...", "..."]}`; the backend serializes the ordered list as a JSON array string and returns it to the tool in question order. Legacy `question` payloads (`{question, options:[string]}`) still render as one question, and legacy clients may continue sending a single `answer` string, which is returned unchanged.

Each SSE event contains a per-session monotonically increasing `id`, `type`, `turnId`, and `data`. Message events use types such as `delta`, `final`, and `usage`; when the model returns reasoning content, a `reasoning` event is emitted with `data` equal to `{"text": "..."}` and is only emitted for the main flow. Each exposed tool schema includes a required `__description` argument (if a tool already defines that reserved property, its schema is left unchanged and no display description is generated); the system prompt asks the model to provide one short sentence in the user's language describing what the current call is doing, and the framework removes the injected `__description` before policy checks, permission prompts, and tool execution. Business arguments named `description` are left untouched and passed through to the tool. `tool` events include `id`, `name`, `status`, `arguments` (the cleaned JSON argument string without the injected `__description`), and `description` (when present) in `data`; `permission` interactions also include `description` when present. The bundled chat UI shows `description` instead of the raw tool name and falls back to the name when it is absent. Terminal statuses `succeeded`, `failed`, `denied`, and `timeout` also include `result` (the output or failure message returned to the model). You can subscribe to events before submitting a message. Tasks keep running after the connection closes. On reconnect, only records after the given cursor are read. When receiving `question` or `permission`, send `data.interactionId` back in the `answers` request. Use `allow` or `deny` for authorization. When resending the same client message, reuse the original `clientMessageId`.

Editing a message overwrites the current session in place instead of creating a branch: `POST /sessions/{id}/edit` validates the request like `/messages` (including `skill`, attachments, vision/model/reasoning checks), removes the target `turnId` and every later turn in that session, keeps earlier turns untouched, compacts the remaining turn events into contiguous sequence numbers starting at 1 with rewritten event IDs, and then queues the edited turn as a new turn under the same session ID and title. The session must be idle with no queued or running turns, otherwise the request returns 409. History for the new run includes only the kept earlier successful turns. Failed and cancelled turns can be edited; their user message must still exist. Reuse a fresh `clientMessageId` for each edit request.

Cancellation does not undo business results already produced. After a service restart, unfinished turns are marked failed and retry starts a new turn. Forking a session copies the selected successful turns and their complete event streams (including reasoning, text deltas, tool calls, plan/task, usage, compaction, interactions, final answer, and done state), remaps session IDs, turn IDs, event sequence numbers, and `parentId` references inside events, and preserves user-message attachments; the source session is untouched and the forked session is idle. Export/import includes only the Q&A text and original attachments of successful turns, not execution events; attachments are stored as Base64 in the exported JSON and revalidated on import for count, size, filename, and MIME type. Legacy exports without an `attachments` field can still be imported. Sessions restored by import or fork use the Agent's default model and the current user's supported preference level. Import is limited to 1000 turns and 5,000,000 characters; attachments remain limited to at most 4 files and 5 MiB per message. Large attachments increase export size and may be constrained by the host's request body limit.

### Storage and Identity

By default, `spring-agent-kit.db` is created in the process working directory; the Demo uses `samples/spring-agent-kit-demo/`. For container deployments, mount a persistent volume, restrict access permissions, and back up regularly. History may contain sensitive business information. The schema script lives at `spring-agent-kit/sql/V1__sessions.sql` in the UI module. On startup, existing SQLite/MySQL databases automatically get `model` and `reasoning_level` columns added to `sak_sessions` and the `sak_preferences` table created; existing sessions default to an empty model and `none`. Backing up before upgrades is still recommended, and rollbacks should use a backup from the matching version.

Logged-in users use the host's Servlet Principal. Anonymous users rely on a 30-day HttpOnly cookie; clearing or expiring it makes prior history inaccessible under the original identity. For cross-tenant isolation, provide an `AgentUserProvider` bean returning a stable unique identifier composed of trusted tenant and user identity. Protect the page and API on the host side, and limit anonymous access, upload size, and model usage.

To use an external database, add the appropriate JDBC driver to the host and explicitly configure the following properties. The Kit does not automatically use `spring.datasource` and does not provide multi-replica execution coordination.

```yaml
spring-agent-kit:
  storage:
    url: ${SPRINGAGENTKIT_STORAGE_URL}
    username: ${SPRINGAGENTKIT_STORAGE_USERNAME}
    password: ${SPRINGAGENTKIT_STORAGE_PASSWORD}
```

### Defining Agents and Tools

Add `@AgentTools` to a host Spring bean and mark business methods with Spring AI's `@Tool`. Spring AI's `ToolCallback` and `ToolCallbackProvider` are also supported. Explicitly select tool names in the Agent's `tools`. The host must still verify whether the current user can access the corresponding business resources.

```yaml
spring-agent-kit:
  agents:
    - id: sales
      name: Sales Assistant
      system-prompt: "Only query orders when the user asks about orders."
      tools: [queryOrder]
      permissions:
        queryOrder: ASK
      max-steps: 12
    - id: writer
      name: Writing Assistant
      system-prompt: "Help users write and revise documents."
```

The example above requires a host tool named `queryOrder`. Beans created with `AgentDefinition.of(id, name, systemPrompt, tools)` are also supported. Implement `ToolPolicy` for dynamic control. Policies include allow (ALLOW), ask (ASK), and deny (DENY). Even after user confirmation, write operations must be authorized and idempotent in the business service.

| Agent Configuration | Default | Purpose |
| --- | --- | --- |
| `models` | Empty | Selectable model names; uses the host model when unspecified |
| `delegates` | Empty | Sub-Agent IDs that can be called |
| `background-tools` | Empty | Tools executed asynchronously within the turn; must also be listed in `tools` |
| `skills` | Empty | Skill names that can be loaded |
| `max-steps` | 24 | Maximum execution steps per turn |
| `max-tokens` | 128000 | Cumulative token budget per turn |
| `context-chars` | 96000 | Context character budget |
| `timeout-seconds` | 600 | Per-turn time limit |
| `tool-timeout-seconds` | 60 | Tool time limit |

### Extensions

- Built-in tools include `ask_question` (structured multi-question input with optional headers, options/descriptions, multiple selection, and custom answers returning a JSON array of answers in order), `todo_write`, and `current_time`. With `delegates` configured, `spawn_agent` can dispatch independent tasks. Background tasks end with the turn and can be managed via `task_status`, `task_wait`, and `task_cancel`.
- Put instructions at `src/main/resources/skills/sales-analysis/SKILL.md` and set `skills: [sales-analysis]` on the Agent. You can also set `spring-agent-kit.skills-directory` to a trusted external root directory. Select by directory name; `load_skill` reads the body and reference `.md`/`.txt` files under `references/` and `templates/` on demand, and does not execute scripts. The Demo includes `demo-guide` and `demo-writer` skills as runnable examples.
- MCP connections are configured by the host's Spring AI client. Register the client-provided `ToolCallbackProvider` as a bean, then add the allowed callback names to `tools`. The Demo enables a pure Java stdio example using `spring-ai-starter-mcp-client` and the MCP Java SDK by default in the single `application.yml` (server-side tools `demo_add` and async task tools `demo_submit_task`, `demo_task_status`, `demo_task_result`, `demo_task_cancel`, `demo_wait_task` are exposed as `mcp_...` through `McpToolNamePrefixGenerator` and launched from the same Demo jar via `PropertiesLauncher`); custom MCP services likewise need prefixed tool names explicitly added to `tools` and `permissions` configured as needed.
- After the host provides a uniquely determinable Spring AI `VectorStore`, add `knowledge_search` to `tools`. By default it filters by document metadata `userId`; enable `spring-agent-kit.shared-knowledge=true` only for publicly shared corpora. Multi-tenant applications must ensure the user identifier includes tenant scope.
- After the host registers a `WebSearchProvider` bean, `web_search` becomes selectable. Before using `web_fetch`, configure trusted HTTPS origins in `spring-agent-kit.web.allowed-origins`, e.g. `[https://docs.example.org]`. Only exact-match origins are allowed; redirects are not followed; at most 256 KiB of UTF-8 text is read. Both tools must be explicitly selected in `tools`.
- Tools can read `userId`, `sessionId`, `agentId`, and `attachments` from Spring AI's `ToolContext`. Do not rely on login context from the HTTP request thread during background execution.
- Uploads use `{name, mimeType, data}`, where `data` is Base64. Each message allows at most 4 attachments totaling 5 MiB, supporting UTF-8 text, Markdown, CSV, JSON, and PNG, JPEG, WebP. Images require `vision: true` on the effective model, otherwise they return 400. Attachments are only supported for normal queued messages.
- Register an `io.github.springagentkit.ui.DocumentParser` bean on the host to enable PDF uploads. The host implements `parsePdf` with limits on parse time, memory, and page count; extracted text enters the current turn context. The Demo includes a sample implementation `PdfDocumentParser` based on Apache PDFBox 3: up to 50 pages, up to ~60000 extracted characters (truncated with a note when exceeded), a 10-second parse deadline, 32 MiB main-memory limit, and a fallback note when no extractable text exists; so the Demo supports PDF uploads directly. Custom host implementations must still enforce their own limits for parse time, memory, and page count.

A custom `AgentService` uses a compatibility path and receives only the current turn's text. To get history, attachments, and interaction events, implement `AgentEngine`. The built-in runtime builds context from the Q&A text of the most recent 100 successful turns, trimming early messages when the character budget is exceeded. Attachments and tool protocols are not replayed verbatim in later turns. The model provider determines actual cache hits. Sub-Agents support one level of delegation and share the main turn budget.

### Page Embedding

Include the following script in a same-origin page to show the floating entry. Specify `data-target="#assistant"` to embed the page in an existing container; the container needs a height. If the application has a context path, add that prefix to both the script URL and the page URL. The host response headers must allow same-origin iframes.

```html
<script src="/spring-agent-kit/widget.js" data-path="/agent" defer></script>
```

Configure the icon path, welcome text, and suggested questions via `spring-agent-kit.ui.logo`, `welcome`, and `suggestions`.

## Development Verification

- `mvn verify` runs the Java tests and builds all modules. Tests use local mock services and isolated SQLite databases; no model API key is needed.
- `python3 spring-agent-kit-ui/src/test/browser/verify.py` checks desktop and mobile layouts using local Chrome or Chromium. Use `CHROME_BIN` to specify the executable. The test uses mocked HTTP and SSE responses. Python and Chrome are only needed for development verification.
- `bash -n agentctl.sh` and `git diff --check` check service script syntax and patch whitespace, respectively.

## Releasing to Maven Central

Prerequisites:

- Verify ownership of the `io.github.leyen-me` namespace on [central.sonatype.com](https://central.sonatype.com/) (GitHub namespace verification through the `leyen-me` account).
- Configure a GPG key for signing and publish the public key to a keyserver.
- Add a `central` server entry in `~/.m2/settings.xml` with a Central Portal user token; never commit credentials or tokens.
- Review the `developers` and `scm` metadata in `pom.xml` (update the placeholder developer email if desired).

Repository: <https://github.com/leyen-me/spring-agent-kit>

```bash
mvn -Prelease clean deploy
```

The `release` profile is inactive by default so ordinary builds and `mvn verify` do not require signing or publishing configuration. Under `-Prelease`, sources and Javadoc jars are attached, artifacts are signed with GPG, and `central-publishing-maven-plugin` publishes them with `autoPublish=true`. The demo module sets `maven.deploy.skip=true`, so only the library modules and the parent POM are published. For a local plugin/Javadoc sanity check without GPG signing:

```bash
mvn -Prelease -Dgpg.skip=true -DskipTests verify
```

## License

[Apache License 2.0](LICENSE)
