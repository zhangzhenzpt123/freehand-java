# Contributing

Thanks for taking a look. This project is an experimental reimplementation of
the FreeHand harness; small, focused changes are easiest to review.

## Development

```bash
./mvnw test
./mvnw spring-boot:run
```

Requirements: JDK 21+ and a POSIX shell (macOS/Linux). The test suite does not
need an API key; it uses local fake HTTP servers.

## Pull requests

- Keep the harness small: prefer changing the runtime or a provider over adding
  a new workflow layer or a large tool suite.
- Add or update a test for behaviour changes. `AgentLoopTest`, `ChatLoopTest`
  and `BashToolTest` are the end-to-end safety net.
- Do not commit API keys, `.env` files, session transcripts or `target/`.
- Keep user-facing documentation in Chinese and English where practical; the
  main README is Chinese.

## Commit style

Short imperative subject, then a body explaining the why. Example:

```text
Keep the turn tail when the model edits its transcript

The model may edit transcript.json from inside a bash call, after the
function_call for this turn has already been appended. Keep those items
after the edited history so the next request still has a tool result.
```

## License

By contributing you agree that your contribution is licensed under the MIT
License (see `LICENSE`).
