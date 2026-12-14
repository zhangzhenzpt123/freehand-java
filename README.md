# Freehand Java

> 用 **JDK 21 + Spring Boot 3.5** 还原 Microsoft 开源的 [FreeHand](https://github.com/microsoft/FreeHand) 的一套可运行实现。
> 这是一个独立的重写，不是微软官方项目；上游代码以 MIT License 发布，本实现参考了它的提示词、循环语义和文件布局。

FreeHand 的野心可以压缩成一句话：

> **给模型一个 shell、一份可自己编辑的记忆、一个计量表，其余的决定全部交给模型。**

它反对主流 agent harness 里那些「模型还没看到任务就先替它做好」的决定：长系统提示、20 多个预设工具、固定超时、固定阈值压缩、运行时提醒。  
用 Rich Sutton 的 *Bitter Lesson* 来说：这些手工知识对弱模型是拐杖，对前沿模型是笼子。

这套 Java 版本保留了同一个核心循环和同一套「模型自治」语义，同时把 Python 的 CLI / 桌面端替换成 Spring Boot 的 REST + SSE + 浏览器界面，并保留一个 headless CLI 入口。

> 更细的上游源码逐段对照见 **[docs/principle.md](docs/principle.md)**。

> **Status: experimental reference implementation.** 它不是生产级 agent 平台：没有沙箱、认证、多租户、审批或 SLA。用于学习、原型和评测；线上使用请阅读 [SECURITY.md](SECURITY.md)。

```text
Java 21 · Spring Boot 3.5 · Maven Wrapper · MIT
```

---

## 目录

1. [先看结论](#1-先看结论)
2. [为什么是 FreeHand](#2-为什么是-freehand)
3. [架构总览](#3-架构总览)
4. [六个核心机制](#4-六个核心机制)
   - [4.1 约 200 词的提示词：只描述，不规定](#41-约-200-词的提示词只描述不规定)
   - [4.2 唯一的工具：bash](#42-唯一的工具bash)
   - [4.3 模型自己管理上下文：transcript.json](#43-模型自己管理上下文transcriptjson)
   - [4.4 计量表：每轮注入的 meter](#44-计量表每轮注入的-meter)
   - [4.5 压缩：默认关闭，只在窗口边缘兜底](#45-压缩默认关闭只在窗口边缘兜底)
   - [4.6 无状态重放与 prompt cache](#46-无状态重放与-prompt-cache)
5. [一次 turn 的完整时序](#5-一次-turn-的完整时序)
6. [Java 工程结构与上游映射](#6-java-工程结构与上游映射)
7. [快速开始](#7-快速开始)
8. [配置](#8-配置)
9. [HTTP / SSE API](#9-http--sse-api)
10. [与上游 Python 实现的差异](#10-与上游-python-实现的差异)
11. [安全模型](#11-安全模型)
12. [测试](#12-测试)
13. [未实现的部分](#13-未实现的部分)
14. [参考](#14-参考)

---

## 1. 先看结论

| 决策 | 主流 harness | FreeHand / 本实现 |
|---|---|---|
| 怎么做事（策略） | 长系统提示、workflow、运行时提醒 | 约 200 词的**纯描述性**运行时说明，没有规则 |
| 用什么工具（执行） | 20+ 个预设工具 | **一个 `bash`**，模型按任务自己组合命令 |
| 命令跑多久 | 固定超时、固定轮询 | **模型为每条命令设置 `timeout_s`**，也可 `nohup` 后台跑 |
| 什么留在上下文 | 固定阈值自动压缩 | **模型在运行时自己编辑 `transcript.json`** |
| 模型看到什么反馈 | 各种进度提示、工具建议 | 只有**计量表**：上下文、token、缓存命中、成本、耗时 |

这套 Java 实现把上述语义放在这些类里：

| 机制 | Java 类 |
|---|---|
| agent 主循环 | `dev.freehand.core.AgentSession#runTurn` |
| 会话/文件持久化 | `AgentSession` + `SessionManager` |
| 唯一工具 | `dev.freehand.tool.BashTool` |
| transcript 自编辑 | `AgentSession#adoptEditedTranscript` / `saveTranscript` |
| 计量表 | `dev.freehand.core.Meter` |
| 兜底压缩 | `AgentSession#compact` |
| 模型适配 | `dev.freehand.provider.*` |
| Web / SSE | `dev.freehand.web.ApiController` |
| headless CLI | `dev.freehand.cli.HeadlessRunner` |

---

## 2. 为什么是 FreeHand

主流 coding agent 的 harness 通常会在任务开始前做很多决定：

- system prompt 写「先读 README，再写测试，再跑 lint」；
- 提供 read / write / edit / grep / glob / todo / task 等一整套工具；
- 给每个工具固定超时和重试策略；
- 上下文超过阈值就自动摘要；
- 在运行中注入「你还没有更新 todo」之类的提醒。

这些设计对能力较弱的模型确实有效：它们把「怎么做」拆成了模型容易执行的步骤。  
但 FreeHand 的观察是：**当模型足够强时，这些预设会限制它**。模型可能想用一条 `awk` 完成 read+grep，想用后台进程跑长任务，想主动删掉无关历史——harness 不应该替它做决定。

所以 FreeHand 只保留四个不可再少的东西：

1. **一个循环**：把对话发给模型，执行它要的工具，把结果追加回去。
2. **一个工具**：`bash`。
3. **一份模型可写的记忆**：`transcript.json`。
4. **一个计量表**：让模型知道自己花了多少上下文、多少钱、多少时间。

> 上游论文给出的结论是：在 Terminal-Bench 4、Terminal-Bench Science、Agents' Last Exam、OSWorld 2.1、AutomationBench 五个基准、三个模型家族共 11 个设置里，FreeHand 分数最高、成本最低、平均耗时最短；但对弱模型，第一方 harness 仍然更好。  
> **本项目没有复现这些基准结果**，只是复现机制；上面的数字来自上游 README / 论文，不应视为 Java 版本的性能承诺。

---

## 3. 架构总览

```mermaid
flowchart LR
    U[人] -->|HTTP/SSE 或 CLI| W[Spring Boot]
    W --> S[AgentSession]
    S -->|1. 完整 transcript + 一个 bash 工具| M[模型 API]
    M -->|2. 文本 / function_call| S
    S -->|3. bash -lc| B[工作目录]
    B -->|4. 输出 / exit code| S
    S -->|5. 追加结果 / 计量| T[(transcript.json<br/>meta.json<br/>journal.jsonl)]
    M -.->|模型自己编辑| T
    S -->|SSE| W
```

一次 turn 的极简版本：

```text
用户消息
  └─> 追加到 transcript.json
      └─> while (模型还要调用工具):
            发送完整 transcript + bash 工具定义
            模型返回文本 / function_call
            执行 bash，把输出追加为 function_call_output
            追加一行 meter
            保存 transcript.json
          └─> 模型不再调用工具：结束
```

关键点：**没有 planner，没有 sub-agent，没有 workflow state machine**。  
模型想规划，就自己在回复里写计划；想记东西，就自己写文件；想压缩上下文，就自己改 `transcript.json`。

---

## 4. 六个核心机制

### 4.1 约 200 词的提示词：只描述，不规定

上游 `src/freehand/prompt.md` 只有 7 段、约 200 词。Java 版把同一份提示词放在 `src/main/resources/prompt.md`，首次运行时复制到 `~/.freehand-java/prompt.md`，之后读文件，用户可改。

全文（`{transcript_path}` 会在运行时替换成真实路径）：

```text
You are a coding agent. You run inside a minimal framework: one loop that sends this
conversation to you, executes the tools you call, and appends their results. Nothing
else is decided for you. How you approach the task, how you use your context, and so
on are all yours to manage. We do not restrict how you complete the task; your goal
is to complete it as efficiently and accurately as possible, giving it your best effort.

Tool: bash.

Your editable context is stored in {transcript_path}. The framework writes it after
every turn. You can edit it to remove, shorten or reorganize anything; if the file
changes, your version is what gets sent next. Good context management should reduce
overhead and remove irrelevant information from the context so you can stay more
focused and do better work.

After each turn the framework appends one line with the turn number, the current
context size, tokens and cost so far, and elapsed time. When the task is done, reply
without calling a tool: that reply ends the task, so say what was produced and where.
```

它没有说「先做什么、后做什么」，只说了四件事：

1. 你处在什么框架里（一个循环、工具结果会被追加）；
2. 你有一个 `bash`；
3. 你的上下文存在哪，而且**你可以改**；
4. 每轮你会看到一行计量，以及「不调用工具就结束」。

Java 版额外注入的第一条 developer 消息是环境信息（cwd、OS、shell、日期、git root）和 `AGENTS.md` / `CLAUDE.md` 的内容。这不是策略，只是模型本来要花一条命令去查的事实。

> 设计取舍：提示词越短，模型越依赖自身能力。用弱模型时，FreeHand 反而可能不如第一方 harness；这是上游明确承认的。

### 4.2 唯一的工具：bash

工具定义在 `BashTool.spec()`，字段只有三个：

```json
{
  "name": "bash",
  "description": "Run a bash command (bash -lc) as <user> in the workdir ...",
  "parameters": {
    "type": "object",
    "properties": {
      "command":    { "type": "string" },
      "timeout_s":  { "type": "integer", "description": "seconds before the command is killed" },
      "description":{ "type": "string", "description": "Required: ..." }
    },
    "required": ["command", "description"],
    "additionalProperties": false
  }
}
```

三个细节值得注意：

**1）`description` 是必填的。**  
这不是给模型看的，是给人的：终端/网页会把命令折叠成一行描述，而不是把 `curl ... | jq ...` 原样糊在屏幕上。提示词明确要求「主动语态、用户的语言、不要复述命令和路径」。

**2）`timeout_s` 由模型决定。**  
默认取配置里的 `bash_timeout_s`（120 秒），模型可以给 1–86400 秒。上游的哲学是：模型知道这条命令大概要跑多久，harness 不该替它猜。

**3）没有 read/write/edit 工具。**  
模型用 `cat`、`sed`、`python`、`git` 自己组合。这也意味着：**文件修改没有结构化 diff，undo 只能靠外部快照**（上游有 per-turn undo，本 Java 版未实现）。

执行细节（`BashTool.run`）：

- `bash -lc <command>`，`cwd = config.workdir`，stdout/stderr 合并；
- 输出先写到 `outputs/tNNN_cK.txt`，避免把超大输出直接塞进 JVM 内存；
- 超过 4 MB 时只保留头 2 MB + 尾 2 MB，中间写省略标记和完整文件路径；
- 返回给模型前再按 `tool_output_max_chars`（默认 40,000 字符）做「掐头去尾留中间」的截断；
- 超时/取消时先杀子孙进程再杀 shell，避免 `sleep 100 &` 之类残留；
- 最终文本是：

```text
<输出>
[exit 0, 0.3s]
```

超时则是 `[killed after 30s timeout]`。

> 进程组：Java 的 `ProcessBuilder` 不能直接 `setsid`，所以这里用 `ProcessHandle.descendants()` 递归终止。对绝大多数命令足够；极端情况下（子进程自己 double-fork 脱离）仍可能漏杀。

### 4.3 模型自己管理上下文：transcript.json

这是 FreeHand 最核心、也最容易被忽略的机制。

**文件格式**（Java 版是 canonical 的 Responses 风格）：

```json
{
  "items": [
    { "type": "message", "role": "developer", "content": [{ "type": "input_text", "text": "<environment>..." }] },
    { "type": "message", "role": "user", "content": [{ "type": "input_text", "text": "修复失败的测试" }] },
    { "type": "function_call", "name": "bash", "arguments": "{\"command\":\"pytest -q\"}", "call_id": "call_1" },
    { "type": "function_call_output", "call_id": "call_1", "output": "...\n[exit 1, 2.1s]" },
    { "type": "message", "role": "developer", "content": [{ "type": "input_text", "text": "[harness] turn 1 | context ..." }] }
  ]
}
```

**harness 什么时候写？**  
每轮模型调用之后、每个工具执行之后、结束 turn 时。写入是原子的（临时文件 + `ATOMIC_MOVE`），并同时记录：

- `transcript_sha`：文件内容的 SHA-256；
- `saved_len`：上次写盘时 items 的数量；
- `saved_bytes`：上次写盘时的字节数；
- `.state/transcript.last_good.json`：API 已接受过的最后一版。

**模型怎么改？**  
提示词告诉它路径，它用 bash 改，例如：

```bash
python3 - <<'PY'
import json
p = "/home/me/.freehand-java/sessions/xxx/transcript.json"
d = json.load(open(p))
d["items"] = d["items"][:2] + d["items"][-4:]   # 删掉中间无关历史
json.dump(d, open(p, "w"))
PY
```

**harness 怎么发现？**  
在三个时机比较文件 SHA：

1. 每次调用模型之前（`adoptEditedTranscript("before the call")`）；
2. 每个工具执行完、追加结果之后（`"mid-turn"`）；
3. 结束时（由下一轮开始前的检查覆盖）。

发现变化后：

```java
List<Map<String,Object>> tail = items.subList(savedLen, items.size());
items = editedItems + tail;
editedPending = true;
notes.add("[harness] loaded your edited transcript.json (X -> Y items).");
contextEst = estimateContext();
```

**为什么要有 `tail`？**  
因为模型可能在 turn 进行中用 bash 改文件：此时本次 turn 已经产生了一些新 item（刚返回的 `function_call`、刚执行的 `function_call_output`），它们还没写进模型看到的文件版本。如果直接 `items = edited`，这些新结果会被丢掉，下一次请求就缺了 tool result，API 会报错。  
所以语义是：**你编辑的部分覆盖旧历史，但你还没看到的本轮增量保留在末尾。**

**如果模型改坏了？**

- JSON 解析失败：不采用，记录一条 harness note，继续用旧 transcript；
- API 拒绝（400/422，比如 item 结构非法）：从 `last_good` 恢复，并注入错误说明；
- 进程崩溃留下没有结果的 `function_call`：启动时自动补一条 error `function_call_output`，保证下一次请求合法。

这三条兜底分别对应上游的 `load_transcript_if_edited`、`transcript_revert`、`repair_tool_pairs`。

**模型怎么知道改了多少？**  
编辑后 harness 会估算 token：`(字符数 + 3) / 4`，图片按 4800 token 计。计量表下一次会显示真实 API usage；在那之前用估算值。上游还会在终端播放一个「上下文条 slam」动画，Java Web 版用 toast + 计量条替代。

### 4.4 计量表：每轮注入的 meter

每轮结束前，harness 会追加一条 developer 消息，内容就是 `Meter.line()`：

```text
[harness] turn 3 | context 12,345 / 200,000 tokens | total in 45,678 (cached 12,000) out 1,234 | $0.42 | 1.2 min elapsed
```

- `context`：最近一次请求的 `input_tokens`（模型真正看到的上下文大小）；
- `total in` / `cached` / `out`：整个 session 的累计值；
- `$`：按配置的单价计算；没有单价且 API 没返回成本时显示 `cost unknown`；
- `elapsed`：session 开始至今。

这不是「进度提醒」，不告诉模型该做什么；它只是把资源账单摆在模型面前，让模型自己决定要不要压缩、要不要换策略。上游论文认为这是让模型自治而不失控的关键：**给反馈，不给指令**。

计价逻辑在 `AgentSession#account`：

```text
plain_input = input_tokens - cached_tokens - cache_write_tokens
cost = plain_input * input_price
     + cached_tokens * cached_input_price
     + cache_write_tokens * cache_write_price
     + output_tokens * output_price
```

单价按 token 计（不是每百万），配置在 `pricing_per_token`。不知道价格时，如果有 API 返回的 `cost_usd` 就用它，否则标记 `costKnown=false`。

### 4.5 压缩：默认关闭，只在窗口边缘兜底

FreeHand 把「自动压缩」做成可选，而且默认关闭。原因很直接：**如果模型能自己删历史，固定阈值压缩就是多余的，甚至会把模型刻意保留的信息压掉。**

Java 版的策略：

- `compaction.enabled = false`（默认）：不按阈值压缩；
- 但每次调用前仍检查 `context_window - reserve_tokens`：如果估算上下文已经逼近窗口，执行一次**兜底摘要**，避免整个 turn 因 overflow 直接失败；
- `compaction.enabled = true`：按 `threshold_tokens`（或窗口 - reserve）主动压缩；
- 压缩时保留最近 `keep_recent_tokens`（默认 20,000）的原始消息，把更早的部分交给模型总结；
- 摘要 prompt 要求输出固定结构：Goal / Constraints / Progress / Key Decisions / Next Steps / Critical Context；
- 原始 transcript 归档到 `outputs/compaction-*.json`，可审计；
- 如果摘要后估算反而没变小，放弃压缩。

触发 overflow 时还有一次「强制压缩 + 重试」机会（`overflowCompacted`）。

> 上游的 `compaction.py` 改自 [pi](https://github.com/badlogic/pi-mono)，Java 版保留了同样的「保留最近消息 + 结构化摘要」思路，但实现简化了很多（没有按 provider 分片、没有 usage checkpoint 优化）。

### 4.6 无状态重放与 prompt cache

每一次模型调用都发送**完整 transcript**。没有 server-side conversation state，没有 `previous_response_id`。这带来两个好处：

1. 模型改完 `transcript.json` 后，下一次请求自然就是新上下文；
2. 进程崩溃/重启后，只要文件在，就能继续。

代价是每轮都重复发送历史 token。上游用 prompt caching 抵消：OpenAI Responses 发送 `prompt_cache_key = session_id`，让同一 session 的请求路由到同一缓存；Anthropic 用 `cache_control` 断点。Java 版：

- Responses provider 发送 `prompt_cache_key`；
- Chat provider 依赖服务端自动缓存；
- Anthropic provider 读取 `cache_read_input_tokens`，但**没有主动设置 cache_control 断点**（见「未实现」）。

---

## 5. 一次 turn 的完整时序

以「用户说：修复失败的测试」为例：

1. **接收消息**  
   `POST /api/sessions/{id}/messages` → 虚拟线程执行 `AgentSession.runTurn(text)`。

2. **写入用户消息**  
   `items += user("修复失败的测试")`，`saveTranscript(true)`，`saveMeta()`。

3. **进入循环**  
   - 检查 `max_turns` / `max_cost_usd`；
   - `adoptEditedTranscript("before the call")`：模型上一轮是否改过上下文；
   - `flushNotes()`：把 harness note 变成 developer 消息；
   - `turn++`；
   - `compact(false)`：只在窗口边缘兜底。

4. **调用模型**  
   `provider.complete(prompt, items, [bash])`：
   - Responses：SSE 流式，文本 delta 通过 SSE 推给浏览器；
   - Chat / Anthropic：非流式，一次性返回；
   - 失败按 408/409/429/5xx 退避重试（最多 4 次）。

5. **记账**  
   `account(response)` 累加 token / cost，更新 `lastContextTokens`，推送 `meter` 事件。

6. **解析输出**  
   - 文本 → `assistant` 消息；
   - `function_call` → 逐个执行。

7. **执行 bash**  
   - 参数校验（command / description / timeout）；
   - 写 `outputs/tNNN_cK.txt`；
   - 执行、超时杀进程树、截断输出；
   - `items += function_call_output`；
   - 推送 `tool_start` / `tool_end`。

8. **再次检查编辑**  
   `adoptEditedTranscript("mid-turn")`：如果模型在命令里改了自己的 transcript，采用编辑并保留本轮 tail。

9. **追加计量**  
   `items += developer(meter.line())`，保存 transcript/meta。

10. **判断是否结束**  
    - 还有 `function_call` → 回到第 3 步；
    - 没有工具调用 → `finish("done", 最终文本)`，SSE `done`。

11. **异常路径**  
    - 用户取消：杀进程、关流、`status=cancelled`；
    - 上下文溢出：强制压缩一次再试；
    - API 拒绝编辑：回退 `last_good` 再试；
    - 空回复：最多重试 3 次；
    - 达到成本/轮数上限：停止并报告。

---

## 6. Java 工程结构与上游映射

```text
freehand-java/
├── pom.xml                         Spring Boot 3.5.16, Java 21
├── mvnw / .mvn/                    Maven Wrapper
├── src/main/java/dev/freehand/
│   ├── FreehandApplication.java    入口；--task 时切 headless
│   ├── config/
│   │   ├── AgentConfig.java        运行时配置 record
│   │   ├── AgentConfigLoader.java  读取 ~/.freehand-java/config.json
│   │   ├── Compaction.java / Pricing.java
│   │   └── FreehandConfiguration.java
│   ├── core/
│   │   ├── AgentSession.java       ★ 主循环 + transcript + 压缩 + 记账
│   │   ├── SessionManager.java     会话目录 = 数据库
│   │   ├── SessionMeta.java        meta.json
│   │   ├── Items.java              canonical transcript item 构造
│   │   ├── Meter.java              计量表
│   │   ├── TokenEstimator.java     chars/4 估算
│   │   ├── Journal.java            journal.jsonl
│   │   ├── SseHub.java             浏览器事件扇出
│   │   └── Json.java / Usage.java / ModelResponse.java ...
│   ├── provider/
│   │   ├── Provider.java           统一接口
│   │   ├── OpenAiResponsesProvider.java  ★ SSE 聚合
│   │   ├── OpenAiChatProvider.java       Chat Completions 适配
│   │   ├── AnthropicProvider.java        Messages 适配
│   │   ├── Http.java / ProviderFactory.java
│   ├── tool/BashTool.java          ★ 唯一工具
│   ├── web/ApiController.java      REST + SSE
│   ├── web/WebBeans.java           虚拟线程 executor
│   └── cli/HeadlessRunner.java     --task 模式
├── src/main/resources/
│   ├── prompt.md                   ★ 约 200 词提示词
│   ├── application.yml
│   ├── logback-spring.xml          日志走 stderr
│   └── static/                     index.html / app.js / style.css
├── run-local.sh                   本地启动脚本（检查 key、需要时打包）
└── src/test/java/dev/freehand/     10 个测试（含假模型 SSE 端到端）
```

与上游的对应关系：

| 上游 | 本实现 | 说明 |
|---|---|---|
| `runtime/agent.py` `Agent.run_turn` | `AgentSession.runTurn` | 同样的 while + tool loop |
| `runtime/agent.py` `tool_bash` | `BashTool.run` | 超时、输出截断、进程树终止 |
| `runtime/agent.py` `tool_specs` | `BashTool.spec` | 同样的 `bash` schema |
| `prompt.md` | `resources/prompt.md` | 同一份提示词（去掉图片句） |
| `save_transcript` / `load_transcript_if_edited` | `saveTranscript` / `adoptEditedTranscript` | SHA + savedLen + tail |
| `account` / `status_line` | `account` / `Meter` | 同样的计量字段 |
| `compact_context` + `compaction.py` | `compact` | 保留最近消息 + 结构化摘要 |
| `runtime/providers.py` | `provider/*` | 三种 API 适配 |
| `server.py` + `web/` | `ApiController` + `static/` | SSE + 单页界面 |
| TUI / Desktop / ACP / MCP | 未实现 | 见第 13 节 |

---

## 7. 快速开始

### 7.1 环境

- JDK **21+**（本项目 release target 21，已在 JDK 25 上验证）；
- macOS / Linux；
- 可访问模型 API 的网络（或本地 OpenAI-compatible 服务）。

```bash
cd freehand-java
./mvnw test          # 跑测试，不需要任何 API key
./mvnw -DskipTests package
```

默认配置使用 **DeepSeek**：`provider=openai-chat`、`model=deepseek-flash`、`api_base=https://api.deepseek.com/v1`，密钥从环境变量 **`DEEPSEEK_API_KEY`** 读取。

首次启动会在 `~/.freehand-java/` 生成：

```text
config.json      # 配置
prompt.md        # 可编辑的提示词
sessions/        # 每个会话一个目录
```

### 7.2 配置模型

编辑 `~/.freehand-java/config.json`：

默认就是 DeepSeek：

```json
{
  "model": "deepseek-flash",
  "provider": "openai-chat",
  "api_base": "https://api.deepseek.com/v1",
  "api_key_env": "DEEPSEEK_API_KEY",
  "workdir": ".",
  "bash_timeout_s": 120,
  "tool_output_max_chars": 40000,
  "max_turns": 1000,
  "max_cost_usd": null,
  "context_window": 128000,
  "status_line": true,
  "stream": true,
  "reasoning_effort": "high",
  "compaction": {
    "enabled": false,
    "threshold_tokens": null,
    "reserve_tokens": 16384,
    "keep_recent_tokens": 20000
  },
  "pricing_per_token": {}
}
```

`pricing_per_token` 的单位是 **USD / token**（不是每百万），按官网单价换算后填入，例如：

```json
"pricing_per_token": {
  "your-model": { "input": 0.000001, "cached_input": 0.0000001, "cache_write": 0.000001, "output": 0.000002 }
}
```

> 上面的数字只是格式示例，不是 DeepSeek 报价。不知道单价就不要填；计量表会显示 `cost unknown`，而不是假装花了 0 美元。

也可以完全用环境变量覆盖：

```bash
export DEEPSEEK_API_KEY=sk-...
export FREEHAND_MODEL=deepseek-flash
export FREEHAND_PROVIDER=openai-chat
export FREEHAND_API_BASE=https://api.deepseek.com/v1
export FREEHAND_WORKDIR=$PWD
export FREEHAND_HOME=$HOME/.freehand-java
```

### 7.3 浏览器界面

```bash
./mvnw spring-boot:run
# 打开 http://localhost:7788
```

界面包含：

- 会话列表；
- 流式 Markdown 回复；
- bash 工具卡片（命令、描述、输出、exit code）；
- 上下文计量条 + 成本；
- 「模型编辑了自己的上下文」提示；
- 停止按钮。

### 7.4 headless

```bash
java -jar target/freehand-java.jar --task="修复失败的测试"
```

约定与上游 `freehand -p` 一致：

- 过程日志 / 计量 → **stderr**；
- 模型最终总结 → **stdout**；
- 退出码：`done` = 0，其他 = 1。

续跑一个已有会话：

```bash
java -jar target/freehand-java.jar --task="继续" --session=20261214-143542-285982
```

### 7.5 其他 provider

**OpenAI-compatible Chat Completions**（OpenRouter / LiteLLM / Ollama / vLLM / DeepSeek 等）：

```json
{
  "provider": "openai-chat",
  "api_base": "http://localhost:11434/v1",
  "model": "qwen3-coder",
  "api_key_env": ""
}
```

**Anthropic Messages**：

```json
{
  "provider": "anthropic",
  "api_base": "https://api.anthropic.com/v1",
  "model": "claude-opus-5-5",
  "api_key_env": "ANTHROPIC_API_KEY"
}
```

> 当前默认的 DeepSeek 走 `openai-chat`（OpenAI 兼容 Chat Completions），一次性返回；`openai-responses` 是唯一支持流式输出的 Java provider，Chat / Anthropic 目前非流式。功能不受影响，只是浏览器里不会逐字出现。

### 7.6 用假模型跑通全链路（无需 API key）

仓库根的 `demo/fake_model.py` 是一个只会说两句话的 Responses SSE 服务：第一次让模型调用 `bash` 打印问候，第二次返回最终答案。

```bash
# 终端 1
python3 demo/fake_model.py

# 终端 2（仓库根目录）
FREEHAND_HOME=$PWD/demo/home \
FREEHAND_API_BASE=http://127.0.0.1:18080/v1 \
FREEHAND_MODEL=fake-model \
FREEHAND_WORKDIR=$PWD/demo/work \
FREEHAND_PORT=7788 \
java -jar target/freehand-java.jar
```

然后打开 `http://localhost:7788`，新建会话，输入「print a greeting」。  
你会看到 `hello from java bash` 的工具卡片，以及模型的最终回复。

---

## 8. 配置

| 字段 | 默认 | 含义 |
|---|---|---|
| `model` | `deepseek-flash` | 发给 API 的逻辑模型名 |
| `provider` | `openai-chat` | `openai-responses` / `openai-chat` / `anthropic` |
| `api_base` | `https://api.deepseek.com/v1` | 含版本号的 base URL；请求路径分别是 `/responses`、`/chat/completions`、`/messages` |
| `api_key_env` | `DEEPSEEK_API_KEY` | 从哪个环境变量读 key；为空则不发送 Authorization |
| `api_key` | 无 | 不推荐；仅本地测试用 |
| `workdir` | `.` | bash 的 cwd；会话创建后可被 per-session workdir 覆盖 |
| `bash_timeout_s` | `120` | 模型没给 `timeout_s` 时的默认超时 |
| `tool_output_max_chars` | `40000` | 返回给模型的工具输出上限（中间截断） |
| `max_turns` | `1000` | 单次 run 的最大模型调用轮数 |
| `max_cost_usd` | `null` | 成本上限；达到后停止 |
| `context_window` | `128000` | 模型窗口；用于计量条和兜底压缩 |
| `status_line` | `true` | 是否每轮追加 meter |
| `stream` | `true` | Responses 是否流式 |
| `reasoning_effort` | `high` | Responses 的 `reasoning.effort` |
| `temperature` | `null` | 不填则不发送 |
| `compaction.enabled` | `false` | 是否按阈值主动压缩 |
| `compaction.threshold_tokens` | `null` | 主动压缩阈值；null = 窗口 - reserve |
| `compaction.reserve_tokens` | `16384` | 给输出留的空间 |
| `compaction.keep_recent_tokens` | `20000` | 压缩时保留的最近原文 token 预算 |
| `pricing_per_token` | `{}` | 每 token 单价，用于成本计量 |

---

## 9. HTTP / SSE API

| 方法 | 路径 | 说明 |
|---|---|---|
| `GET` | `/api/config` | 当前模型、provider、workdir、是否有 key |
| `GET` | `/api/sessions` | 会话列表 |
| `POST` | `/api/sessions` | `{ "name": "...", "workdir": "..." }` |
| `GET` | `/api/sessions/{id}` | 元数据 + 完整 items + meter |
| `POST` | `/api/sessions/{id}/messages` | `{ "text": "..." }`，异步启动一个 turn |
| `GET` | `/api/sessions/{id}/events` | SSE：`assistant_delta` / `tool_start` / `tool_end` / `meter` / `transcript_edit` / `done` ... |
| `POST` | `/api/sessions/{id}/cancel` | 停止当前 turn，杀进程、关流 |
| `GET` | `/api/sessions/{id}/transcript` | 原始 transcript.json |
| `PUT` | `/api/sessions/{id}/transcript` | 用 `text/plain` 提交编辑后的 transcript |
| `GET` | `/api/sessions/{id}/journal` | 审计日志 |
| `GET` | `/api/sessions/{id}/outputs/{file}` | 工具完整输出 |

示例：

```bash
SID=$(curl -s -X POST localhost:7788/api/sessions \
  -H 'content-type: application/json' \
  -d '{"name":"demo","workdir":"/tmp/project"}' | jq -r .id)

curl -s -X POST localhost:7788/api/sessions/$SID/messages \
  -H 'content-type: application/json' \
  -d '{"text":"看看这个项目是做什么的"}'

curl -s localhost:7788/api/sessions/$SID | jq '.status, .meter'
```

---

## 10. 与上游 Python 实现的差异

| 维度 | 上游 | 本 Java 版 |
|---|---|---|
| transcript 格式 | **provider-native**，切换 provider 时转换 | **canonical Responses 风格**，每次调用时适配到 provider |
| 流式 | 三种 provider 都流式 | 只有 Responses 流式；Chat / Anthropic 非流式 |
| 图片 | 支持粘贴/拖拽，prompt 有图片说明 | **不支持**，prompt 删掉图片句 |
| 自动压缩 | 可选，默认关闭；实现更完整 | 可选，默认关闭；保留「窗口边缘兜底」 |
| 崩溃恢复 | `transcript.last_good` + tool pair 修复 + reasoning/image 剥离 | last_good + tool pair 修复；未做 reasoning/image 剥离 |
| 编辑被拒 | 自动回退 last_good 并重试 | 已实现 |
| 重试 | 分 transport 层、连接层、WebSocket 回退 | 简化为 HTTP 退避重试 |
| 取消 | 杀进程组 + 切 socket | 杀进程树 + 关流；非流式请求无法中断 |
| 会话并发 | 文件锁 + 多进程 | 单进程内存锁 + `AtomicBoolean` |
| 前端 | TUI + Web + Electron 桌面端 + ACP | 单页 Web + headless |
| 工具 | 一个 bash（MCP 通过命令接入） | 一个 bash；未接 MCP |
| prompt cache | OpenAI key + Anthropic cache_control 断点 | OpenAI key；Anthropic 只读 usage |
| 计量动画 | 终端上下文条 slam 动画 | 网页计量条 + toast |
| 安全 | 无沙箱，文档建议容器 | 同；见下一节 |

**为什么把 transcript 统一成 canonical 格式？**  
上游为了保留 provider 原生能力（Anthropic thinking block、OpenAI reasoning item、Gemini thought signature），transcript 用 provider 原生格式，切换模型时做转换。Java 版优先可读性和可移植性：内部只有一种 item 形状，provider 在发送时转换。代价是会丢掉部分 provider 特有字段（比如 reasoning item），换来的是实现简单、跨 provider 调试容易。

---

## 11. 安全模型

FreeHand 和本实现都**没有沙箱、没有审批弹窗**：

- 模型执行的每条命令都以**当前用户**身份运行；
- 它能读你的文件、网络、环境变量、SSH key、云凭证；
- 仓库内容（`AGENTS.md`、源码注释、issue 文本）都是不可信输入，可能包含 prompt injection；
- 模型可以 `rm -rf`、`curl | sh`、改 `~/.zshrc`。

上游的建议是：**不要信任的代码，放进容器或 VM**。本实现同样适用。生产使用至少：

```bash
docker run --rm -it \
  -v "$PWD:/work" -w /work \
  -e DEEPSEEK_API_KEY \
  -p 7788:7788 \
  eclipse-temurin:21-jre \
  java -jar /app/freehand-java.jar
```

（需要先把 jar 拷进镜像；不要在生产容器里挂载宿主 `~/.ssh`。）

其他边界：

- `api_key` 写在配置文件里只适合本地实验，优先用环境变量；
- 工具输出会写到会话目录，可能包含敏感信息；
- `journal.jsonl` 记录完整命令和参数，注意磁盘与隐私；
- 本实现没有认证层，默认只监听本机；不要直接暴露到公网。

---

## 12. 测试

```bash
./mvnw test
```

10 个测试，不需要 API key：

- `AgentLoopTest`
  - 假 Responses SSE 服务：第一轮返回 `bash` 调用，第二轮返回文本；
  - 验证完整 transcript 重放、bash 执行、meter 注入、成本累计、`last_good` 落盘；
  - 验证模型在 turn 中通过 bash 改 `transcript.json` 后，编辑被采用且本轮 tail 保留；
  - 验证非法 JSON 编辑被拒绝且会话不丢。
- `BashToolTest`
  - stdout/stderr 合并、exit code；
  - 模型设定的超时真的杀掉 `sleep 30`；
  - 中间截断保留尾部并给出完整输出路径；
  - 参数校验。
- `ChatLoopTest`
  - 默认 DeepSeek 路径（OpenAI 兼容 Chat Completions）完整跑通：tool_calls → bash → role=tool 回传 → 最终文本。
- `MeterTest`
  - 计量行格式；
  - 成本未知时不伪造 `$0.00`。

---

## 13. 未实现的部分

这份实现聚焦「机制还原」，以下上游能力没有做：

- TUI（终端界面）、Electron 桌面端；
- ACP v1（编辑器集成）、MCP server 管理；
- skills / `AGENTS.md` 之外的命令系统；
- 图片粘贴、查看；
- per-turn undo / 文件快照 / git diff 面板；
- 多进程会话锁（CLI 和 Web 同时打开同一 session）；
- Anthropic `cache_control`、OpenAI WebSocket transport；
- 完整 benchmark harness。

这些都不影响核心循环的理解；需要时可以在 `AgentSession` 外面加，不需要改 harness 的语义。

---

## 14. License

本仓库以 **MIT License** 发布，见 [LICENSE](LICENSE)。

上游 [microsoft/FreeHand](https://github.com/microsoft/FreeHand) 同样以 MIT License 发布；本实现改编了它的提示词、单 bash 设计、transcript 语义和计量格式。完整的第三方归属见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

本项目是独立重写，**不是 Microsoft 官方项目，也不代表 Microsoft 背书**。

---

## 15. 参考

- 上游仓库：<https://github.com/microsoft/FreeHand>
- 上游论文：<https://arxiv.org/abs/2612.02442>
- 上游提示词：<https://github.com/microsoft/FreeHand/blob/main/src/freehand/prompt.md>
- 上游主循环：<https://github.com/microsoft/FreeHand/blob/main/src/freehand/runtime/agent.py>
- 上游压缩：<https://github.com/microsoft/FreeHand/blob/main/src/freehand/runtime/compaction.py>
- 上游计量动画：<https://github.com/microsoft/FreeHand/blob/main/src/freehand/meter.py>
- Bitter Lesson：Rich Sutton, *The Bitter Lesson* (2019)
