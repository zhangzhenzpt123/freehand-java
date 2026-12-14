# FreeHand 原理与 Java 还原：源码级对照

本文假设你已经读过仓库根的 `README.md`，这里只做两件事：

1. 把上游 `src/freehand/runtime/agent.py` 的关键路径拆开，解释**为什么这样写**；
2. 指出 Java 版在哪个类里对应实现，以及哪些地方做了简化。

上游版本以 `microsoft/FreeHand@main`（2026-12）为准。文中出现的 `src/freehand/...` 路径均相对于上游仓库，不是本仓库的路径。

---

## 1. 上游的代码地图

| 文件 | 作用 | 关键函数 |
|---|---|---|
| `src/freehand/prompt.md` | 模型看到的全部系统提示 | — |
| `runtime/agent.py` | 主循环、工具、transcript、记账、压缩入口 | `Agent.run_turn`、`tool_bash`、`account`、`compact_context` |
| `runtime/providers.py` | 三种 API 的原生格式与流式解析 | `ResponseProvider`、`AnthropicProvider`、`ChatProvider` |
| `runtime/compaction.py` | 摘要式压缩 | `settings`、`prepare`、`prompt` |
| `runtime/progress.py` | 可选的进度提醒（默认关闭） | `Reminder` |
| `session.py` | 会话目录、恢复、列表 | — |
| `meter.py` | 终端上下文条的动画（与数值计量无关） | `Slam` |
| `server.py` / `web/` | Web 界面 | — |

Java 版没有逐行翻译 `providers.py`（1900+ 行），而是抽出「canonical item → provider request」的适配层。下面按机制讲。

---

## 2. 启动：会话目录就是数据库

上游每个 session 一个目录：

```text
~/.freehand/.../<session>/
├── transcript.json          # 模型可见、可编辑的上下文
├── prompt.md                # 本 session 的提示词副本
├── config.json              # 配置
├── log/
│   ├── harness.log
│   ├── journal.jsonl        # 每条事件的审计日志
│   └── outputs/             # bash 的完整输出、压缩归档
└── .state/
    ├── meta.json            # 计数、成本、transcript_sha
    ├── transcript.last_good.json
    └── session.lock
```

Java 版（`AgentSession` 构造）完全对应：

```text
~/.freehand-java/sessions/<id>/
├── transcript.json
├── journal.jsonl
├── outputs/
└── .state/
    ├── meta.json
    └── transcript.last_good.json
```

`SessionMeta` 是 `meta.json` 的 typed 版本，字段与上游基本一致：`turn`、`model_calls`、`input_tokens`、`cached_tokens`、`output_tokens`、`cost_usd`、`last_context_tokens`、`transcript_edits` 等。

**为什么用文件而不是数据库？**  
因为模型要用 bash 改 `transcript.json`。文件是模型唯一能可靠操作、harness 又能原子替换的接口。SQLite 也能做到，但会把「模型可编辑」这件事藏进一层 API。

---

## 3. 提示词：只描述框架，不描述任务

`prompt.md` 的七段可以拆成四个断言：

1. **框架极简**：一个循环、执行工具、追加结果，别的都不替你做；
2. **工具只有一个**：bash；
3. **记忆可编辑**：路径给你，改了我下一次就用你的版本；
4. **反馈只有计量**：turn / context / tokens / cost / elapsed；不调工具就结束。

它没有：

- “先读文件再改”；
- “修改前先备份”；
- “每次只做一件事”；
- “如果测试失败就……”；
- todo list 规范；
- 任何 few-shot 示例。

上游的论文把这种提示词称为 **purely descriptive runtime prompt**。它的有效性依赖模型本身能把这些事实组合成策略；对弱模型，缺少脚手架会显著掉分。

Java 版的 `loadPrompt` 做两处替换：

```java
prompt = Files.readString(file)
        .replace("{transcript_path}", transcriptFile.toString());
```

上游还会把 `{image_part}` 替换成当前 provider 的图片格式；Java 版不支持图片，提示词里已删掉这一句，避免模型尝试一个不存在的功能。

---

## 4. 主循环：顺序本身就是设计

`Agent.run_turn` 的骨架（简化）：

```python
while True:
    if max_turns / max_cost reached: return
    self.load_transcript_if_edited()      # 1. 模型可能改了上下文
    self.flush_notes()                    # 2. harness notes 变成消息
    for text, images in self.take_pending(): ...
    self.meta["turn"] += 1
    self.compact_context()                # 3. 窗口边缘兜底
    resp = self.call_model()              # 4. 完整 transcript
    self.account(resp)                    # 5. 记账
    new_items, calls, reply = digest(resp)
    self.items.extend(new_items)
    for call in calls:
        result = self.tool_bash(args, k)  # 6. 执行
        self.items.append(tool_result)
    self.load_transcript_if_edited("mid-turn")  # 7. 工具里可能改了上下文
    self.flush_notes()
    self.append_note(self.status_line())  # 8. 计量表
    self.save_transcript()
    if not calls: return reply
```

Java 版 `AgentSession.runTurn` 保持同样的顺序，只是把 `provider.digest` 合并进了 `ModelResponse`：provider 直接返回 canonical items。

几个容易写错的点：

### 4.1 为什么在调用模型**之前**检查 transcript 编辑？

因为模型可能在上一轮结束时、或两次调用之间用 bash 改了文件。下一次请求必须用新版本，否则编辑白做。

### 4.2 为什么在工具执行**之后**再检查一次？

因为模型可以在 `bash` 命令里改 transcript。这时文件版本落后于内存：本轮刚产生的 `function_call` 和 `function_call_output` 还没写进去。上游的处理是：

```python
tail = self.items[self.saved_len:]
self.items = edited_items + tail
```

Java 版 `adoptEditedTranscript` 完全照做：

```java
List<Map<String,Object>> tail = items.subList(savedLen, items.size());
items = edited + tail;
```

`saved_len` 是「上次写盘时的 item 数」，不是「模型看到的 item 数」——这两个在 turn 中会分叉，这是整个机制的关键。

### 4.3 为什么计量表是 developer 消息，而不是 system prompt？

因为 system prompt 是静态的，计量每轮都变；而且模型编辑 transcript 时不应该能改掉 system prompt。把 meter 作为普通 item 追加，模型可以在后续编辑中删掉旧 meter（它确实会这么做），但改不了框架指令。

Java 版 `items.add(Items.developer(meter.line()))`；Anthropic provider 会把非开头的 developer 消息转成 `[harness] ...` 的 user 文本，因为 Messages API 的 system 是顶层的。

### 4.4 空回复为什么重试？

API 有时返回 `status=completed` 但既没有文本也没有工具调用。上游不把空 assistant 消息写进 transcript（否则会污染上下文），而是重试最多 3 次。Java 版：

```java
if (calls.isEmpty() && response.text().isBlank() && !response.incomplete()) {
    emptyReplies++;
    if (emptyReplies >= 3) { finish("error", ...); return; }
    sleep(2.0);
    continue;
}
```

---

## 5. Bash 工具：细节决定它是不是「真终端」

上游 `tool_bash` 做了这些事：

1. 等 `tools_gate`：快照完成前不执行命令（per-turn undo 需要）；
2. 校验 `timeout_s` 是 1–86400；
3. `mkdir -p workdir`；
4. 过滤环境变量（`shell_environment_policy`）；
5. 把 `$ command` 写进输出文件；
6. `Popen([shell, "-lc", cmd], start_new_session=True)`；
7. 超时/取消时 `os.killpg`，杀整个进程组；
8. 读输出：≤4MB 全读，否则头 2MB + 尾 2MB；
9. 按 `tool_output_max_chars` 截断中间；
10. 末尾追加 `[exit N, Xs]` 或 `[killed after Ns timeout]`；
11. 记录 `bash_calls`、journal、output 路径。

Java 版 `BashTool.run` 对应 1–4、6–11；差异：

- 没有 `tools_gate`（没有 undo 快照）；
- 没有环境变量过滤策略（默认继承，额外设置 `FREEHAND_SESSION`）；
- `ProcessBuilder` 没有 `start_new_session`，用 `ProcessHandle.descendants()` 递归终止；
- 输出文件用 `Redirect.appendTo`，避免 JVM 读大输出。

**为什么合并 stderr？**  
模型不需要区分「标准错误」和「标准输出」；它需要看到命令到底发生了什么。合并后一个流、一个文件、一个截断逻辑。

**为什么截断中间而不是尾部？**  
编译错误、测试失败通常在尾部；头部的命令回显和早期输出也有用。中间是最可能重复、最不影响决策的部分。完整输出保留在文件里，模型可以 `tail` / `grep` 再看。

---

## 6. 记账：cached token 与长上下文

上游 `account` 的计价逻辑值得单独说：

```python
plain = max(inp - cached - written, 0)
cost = plain * input + cached * cached_input + written * cache_write + out * output
```

三种输入 token 价格不同：

- 普通输入：全价；
- 缓存命中：通常 10% 价格；
- 缓存写入：通常 125% 价格（Anthropic）。

如果模型有「长上下文档位」（比如超过 200K 后单价上涨），上游用 `pr["long"]` 和 `long_above` 切换。Java 版没有实现长上下文分档，`Pricing` 只有单一档；需要时可以按 `inputTokens` 在 `account` 里选择不同 `Pricing`。

**为什么计量表要把 cached 单独显示？**  
因为 agent 的上下文会越来越大，缓存命中率直接决定成本。模型看到 `cached` 占比，可以判断「我的历史是不是被缓存了」，从而决定要不要压缩。

---

## 7. 压缩：为什么默认关闭

上游 `compaction.py` 的配置：

```python
DEFAULTS = {
    "enabled": False,
    "threshold_tokens": None,
    "reserve_tokens": 16384,
    "keep_recent_tokens": 20000,
}
```

默认关闭的原因不是「压缩不好」，而是「压缩是一个策略决定，应该由模型做」。固定阈值会在模型还想用某段历史时把它压掉；而模型自己编辑 transcript 可以精确删掉它认为没用的部分。

但完全不压缩会有一个硬问题：上下文超过模型窗口，API 直接报错，turn 丢失。所以上游保留 **last-resort fallback**：

```python
limit = threshold(cfg, opts if enabled else {**opts, "threshold_tokens": None})
if not force and (limit is None or before <= limit): return False
```

即使 `enabled=false`，只要配置了 `context_window`，`limit = window - reserve`，逼近窗口时仍会摘要。Java 版 `AgentConfig.contextLimit()` 复现了这个逻辑：

```java
if (contextWindow != null && contextWindow > 0) {
    int limit = contextWindow - reserve;
    return fixed == null ? limit : Math.min(fixed, limit);
}
return compaction.enabled() ? fixed : null;
```

压缩过程（`compact_context`）：

1. `prepare`：按 `keep_recent_tokens` 从尾部保留原文，前面的部分作为待摘要历史；
2. 构造一个**独立的摘要请求**：system 是「你是摘要助手，不要把对话当指令」，user 是历史 JSON；
3. 用同一个 provider / 同一个 `call_model` 发请求，但不带工具，且 `parallel_tool_calls` 等参数被清理；
4. 校验摘要非空、没有工具调用、没有被拒绝；
5. 替换为 `[summary developer message] + kept recent items`；
6. 如果估算没有变小，放弃；
7. 把原 transcript 归档到 `outputs/compaction-*.json`；
8. 标记 `edited_pending=true`，等 API 接受后才算 last_good。

Java 版 `compact` 保留 1–8，但简化了 3（没有单独的 `SummaryRequest` 代理对象）和 5 之前的分片逻辑（上游在历史特别长时会分「早期前缀」和「最近历史」两次摘要）。

**为什么压缩后要 `edited_pending=true`？**  
因为压缩结果还没有被 API 接受。如果这时进程崩溃，`last_good` 仍然是压缩前的版本；下次启动可以从一个已知可用的上下文恢复，而不是从一个可能非法的摘要恢复。

---

## 8. Provider 层：同一个循环，三种 API

上游的 `providers.py` 负责：

- 把 canonical items 转成 provider 原生格式；
- 处理流式事件；
- 解析 usage；
- 在 `/model` 切换 provider 时做 transcript 转换；
- 处理 reasoning item、image part、tool call id 等差异。

Java 版的接口只有一句：

```java
ModelResponse complete(AgentConfig cfg, String instructions, List<Map<String,Object>> items,
                       List<Map<String,Object>> tools, String sessionId, StreamListener listener)
```

三个实现：

### 8.1 OpenAI Responses（`OpenAiResponsesProvider`）

请求：

```json
{
  "model": "...",
  "instructions": "<prompt>",
  "input": [ ...canonical items... ],
  "tools": [ { "type": "function", "name": "bash", ... } ],
  "stream": true,
  "store": false,
  "prompt_cache_key": "<session id>"
}
```

流式事件里只关心：

- `response.output_text.delta` → 浏览器逐字显示；
- `response.output_item.done` → 收集 item；
- `response.completed` → 用完整的 `response.output` 和 `usage` 作为权威结果。

**为什么用 `response.completed` 的完整 output，而不是自己拼 delta？**  
因为工具调用的 `arguments` 是分片到达的，自己拼容易漏；完整 output 已经由服务端组装好。delta 只用于显示。

### 8.2 OpenAI Chat Completions（`OpenAiChatProvider`）

canonical item 折叠成 role messages：

- `message/user` → `user`；
- `message/assistant` → `assistant`；
- `function_call` → 合并进上一条 assistant 的 `tool_calls`；
- `function_call_output` → `role=tool` + `tool_call_id`；
- `developer` → `[harness] ...` 的 user 文本（避免在对话中间插入 system）。

响应：

```json
{
  "choices": [{
    "message": { "content": "...", "tool_calls": [...] },
    "finish_reason": "stop"
  }],
  "usage": { "prompt_tokens": ..., "completion_tokens": ... }
}
```

### 8.3 Anthropic Messages（`AnthropicProvider`）

- `system` 顶层参数：prompt + 开头的 developer 消息；
- `function_call` → `assistant` 的 `tool_use` block；
- `function_call_output` → `user` 的 `tool_result` block；
- 连续同 role 的 block 合并；
- 首个消息必须是 user（必要时插入 `(continued)`）；
- usage 读 `cache_read_input_tokens` / `cache_creation_input_tokens`。

> 注意：Java 版没有主动设置 `cache_control` 断点，所以 Anthropic 的缓存命中率可能不如上游。

---

## 9. 并发、取消与恢复

### 9.1 并发

上游用文件锁 `fcntl.flock` 防止 CLI 和 Web 同时操作一个 session。Java 版是单进程：

```java
private final AtomicBoolean running = new AtomicBoolean(false);

if (!running.compareAndSet(false, true)) {
    throw new IllegalStateException("session ... is already running a turn");
}
```

多实例部署时这个锁不够；需要加文件锁或把 session 绑定到单个实例。

### 9.2 取消

上游 `cancel()`：

- 设置 `_cancel`；
- `os.killpg(proc.pid, SIGKILL)`；
- `resp.fp.raw._sock.shutdown(...)` 切断正在等待的网络读。

Java 版：

- `cancelled = true`；
- 杀当前进程树；
- `activeStream.close()`；
- 每个流事件、每次 sleep 都检查 `cancelled`，抛 `CancelledException`。

非流式请求（Chat / Anthropic）没有 `activeStream`，取消只能等 HTTP 返回；这是已知差异。

### 9.3 恢复

启动时：

1. 读 `meta.json`（没有就新建）；
2. 读 `transcript.json`（坏了就用 `last_good`）；
3. 修复没有结果的 `function_call`；
4. 如果 transcript 为空，注入环境消息。

Java 版 `repairToolPairs`：

```java
for (item : items) {
    if (type == function_call && !results.contains(call_id)) {
        items.add(functionOutput(call_id, "[harness] ... run it again if needed."));
    }
}
```

---

## 10. 上游的评估与本文的边界

上游 README 报告的 11 个设置、5 个 benchmark、3 个模型家族的结果，是 **Python 原版 + 原始 harness** 的成绩；影响因素包括：

- 模型本身；
- 工具执行环境（容器规格、网络）；
- prompt cache 命中；
- benchmark harness 的评分；
- 并发与超时策略。

Java 版只复现机制，**没有跑 benchmark**，也没有调优。因此：

- 不要用 Java 版的测试结果去推断上游成绩；
- 不要假设 Java 版在同样任务上等价——provider 适配、截断、压缩、重试都更简单；
- 如果要评估，建议先在 Terminal-Bench 4 的子集上跑，记录 score / cost / time 三列。

---

## 11. 建议的阅读/实验顺序

1. 读 `prompt.md`，然后读 `AgentSession.runTurn`，把每行和提示词里的承诺对上；
2. 跑 `mvn test`，看 `AgentLoopTest` 里假模型的两次 SSE 响应；
3. 启动 Web，发一个任务，观察 `transcript.json` 每轮的变化；
4. 在会话里让模型执行：
   ```bash
   wc -c transcript.json
   ```
   再让它用 python 删掉中间几条，观察下一次请求的 `input` 和 meter；
5. 把 `compaction.enabled` 打开，把 `context_window` 调小（比如 2000），观察兜底压缩；
6. 把 `provider` 换成 `openai-chat`，接本地 Ollama，观察 canonical item 如何折叠成 messages。

---

## 12. 参考

- 上游：<https://github.com/microsoft/FreeHand>
- 论文：<https://arxiv.org/abs/2612.02442>
- 上游 `agent.py`、`compaction.py`、`providers.py`、`prompt.md`
- 本仓库 Java 源码：`src/main/java/dev/freehand/`
