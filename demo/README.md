# Fake model demo

`fake_model.py` is a tiny OpenAI Responses-compatible SSE server:

- request 1 returns a `bash` tool call (`printf 'hello from java bash\n'`);
- request 2 returns the final text.

It lets you exercise the whole loop — HTTP → AgentSession → bash → tool result → second model call — without an API key.

```bash
python3 demo/fake_model.py

FREEHAND_HOME=$PWD/demo/home \
FREEHAND_API_BASE=http://127.0.0.1:18080/v1 \
FREEHAND_MODEL=fake-model \
FREEHAND_WORKDIR=$PWD/demo/work \
FREEHAND_PORT=7788 \
java -jar target/freehand-java.jar
```

Open <http://localhost:7788>, create a session, and type `print a greeting`.
