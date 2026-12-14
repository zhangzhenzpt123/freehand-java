package dev.freehand;

import dev.freehand.core.AgentSession;
import dev.freehand.core.Items;
import dev.freehand.core.Json;
import dev.freehand.core.SessionMeta;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AgentLoopTest {
    @TempDir
    Path temp;

    @Test
    void runsBashThenFinishesAndKeepsTheMeterInContext() throws Exception {
        Path home = temp.resolve("home");
        Path workdir = temp.resolve("work");
        Files.createDirectories(workdir);
        String call = Json.writeCompact(TestSupport.functionCallItem("echo hello", "Print hello", "call_1"));
        String first = TestSupport.sse(
                TestSupport.functionCallDone(0, "echo hello", "Print hello", "call_1"),
                TestSupport.completed("[" + call + "]", 30, 5));
        String answer = "All done.";
        String second = TestSupport.sse(
                TestSupport.textDone(0, answer),
                TestSupport.completed("[" + Json.writeCompact(TestSupport.messageOutput(answer)) + "]", 50, 7));
        try (TestSupport.FakeServer server = new TestSupport.FakeServer(List.of(first, second))) {
            AgentSession session = new AgentSession(TestSupport.config(home, workdir, server.base()), "s1", "test");
            session.runTurn("run echo");

            SessionMeta meta = session.meta();
            assertThat(meta.status).isEqualTo("done");
            assertThat(meta.finishSummary).isEqualTo(answer);
            assertThat(meta.turn).isEqualTo(2);
            assertThat(meta.bashCalls).isEqualTo(1);
            assertThat(meta.inputTokens).isEqualTo(80);
            assertThat(meta.outputTokens).isEqualTo(12);
            assertThat(meta.lastContextTokens).isEqualTo(50);
            assertThat(meta.costUsd).isGreaterThan(0);
            assertThat(server.calls()).isEqualTo(2);

            // The request is the whole transcript, plus the one bash tool and the short prompt.
            var firstRequest = server.request(0);
            assertThat(firstRequest.path("model").asText()).isEqualTo("fake-model");
            assertThat(firstRequest.path("tools").path(0).path("name").asText()).isEqualTo("bash");
            assertThat(firstRequest.path("input").toString()).contains("run echo");

            // The tool result and the meter are in the transcript the next call receives.
            var secondRequest = server.request(1);
            assertThat(secondRequest.path("input").toString()).contains("hello")
                    .contains("[harness] turn 1 | context 30 / 200,000 tokens")
                    .contains("total in 30 (cached 0) out 5");

            String transcript = session.transcriptText();
            assertThat(transcript).contains("function_call_output").contains(answer)
                    .contains("[harness] turn 2");
            assertThat(Files.exists(session.home().resolve(".state/transcript.last_good.json"))).isTrue();

            List<Map<String, Object>> items = session.items();
            assertThat(items.stream().anyMatch(i -> Items.type(i).equals("function_call_output"))).isTrue();
        }
    }

    @Test
    void adoptsATranscriptEditedByBashMidTurnAndKeepsTheTail() throws Exception {
        Path home = temp.resolve("home");
        Path workdir = temp.resolve("work");
        Files.createDirectories(workdir);
        Path transcript = home.resolve("sessions/s1/transcript.json");
        Path script = workdir.resolve("rewrite.py");
        Files.writeString(script, """
                import json
                items = [{"type": "message", "role": "user",
                          "content": [{"type": "input_text", "text": "compressed memory"}]}]
                open(%s, "w").write(json.dumps({"items": items}))
                """.formatted(Json.writeCompact(transcript.toString())));

        String call = Json.writeCompact(TestSupport.functionCallItem("python3 rewrite.py", "Rewrite the transcript", "call_1"));
        String first = TestSupport.sse(
                TestSupport.functionCallDone(0, "python3 rewrite.py", "Rewrite the transcript", "call_1"),
                TestSupport.completed("[" + call + "]", 40, 4));
        String second = TestSupport.sse(
                TestSupport.textDone(0, "Compressed."),
                TestSupport.completed("[" + Json.writeCompact(TestSupport.messageOutput("Compressed.")) + "]", 25, 3));
        try (TestSupport.FakeServer server = new TestSupport.FakeServer(List.of(first, second))) {
            AgentSession session = new AgentSession(TestSupport.config(home, workdir, server.base()), "s1", "test");
            session.runTurn("compress your context");

            assertThat(session.meta().status).isEqualTo("done");
            assertThat(session.meta().transcriptEdits).isGreaterThanOrEqualTo(1);
            assertThat(session.transcriptText()).contains("compressed memory");
            // The function call and its result were appended after the edit and survive.
            assertThat(session.transcriptText()).contains("function_call_output");
            assertThat(session.transcriptText()).doesNotContain("<environment>");
            assertThat(Files.readString(session.home().resolve("journal.jsonl"))).contains("transcript_edit");
        }
    }

    @Test
    void refusesInvalidTranscriptEditsWithoutLosingTheSession() throws Exception {
        Path home = temp.resolve("home");
        Path workdir = temp.resolve("work");
        Files.createDirectories(workdir);
        try (TestSupport.FakeServer server = new TestSupport.FakeServer(List.of(
                TestSupport.sse(TestSupport.completed("[]", 1, 1))))) {
            AgentSession session = new AgentSession(TestSupport.config(home, workdir, server.base()), "s1", "test");
            int before = session.items().size();
            Files.writeString(session.transcriptFile(), "{not json");
            assertThat(session.adoptEditedTranscript("test")).isFalse();
            assertThat(session.items()).hasSize(before);
            assertThat(session.transcriptText()).isEqualTo("{not json");
        }
    }
}
