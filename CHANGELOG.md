# Changelog

## 0.1.0 — 2026-12-14

Initial public reference implementation.

- JDK 21 + Spring Boot 3.5 agent runtime with a single `bash` tool.
- Model-managed `transcript.json`: SHA-based edit detection, tail preservation,
  `last_good` restore and tool-pair repair.
- Per-turn meter (context, tokens, cached tokens, cost, elapsed time).
- Provider adapters for OpenAI Responses (streaming), OpenAI-compatible Chat
  Completions and Anthropic Messages.
- Optional compaction, off by default with a window-edge fallback.
- Browser UI with SSE streaming, tool cards and context meter.
- Headless `--task` mode with activity on stderr and the answer on stdout.
- Tests with local fake model servers; no API key required.
