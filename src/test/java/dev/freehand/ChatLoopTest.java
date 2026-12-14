package dev.freehand;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.freehand.config.AgentConfig;
import dev.freehand.config.Compaction;
import dev.freehand.config.Pricing;
import dev.freehand.core.AgentSession;
import dev.freehand.core.Json;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** The default DeepSeek path: OpenAI-compatible Chat Completions with function calling. */
class ChatLoopTest {
    @TempDir
    Path temp;

    @Test
    void runsTheDefaultChatProviderEndToEnd() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            JsonNode request = Json.parse(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            int n = calls.incrementAndGet();
            String body;
            if (n == 1) {
                body = """
                        {"id":"c1","model":"deepseek-flash","choices":[{"message":{"role":"assistant","content":null,
                        "tool_calls":[{"id":"call_1","type":"function","function":{"name":"bash",
                        "arguments":"{\\"command\\":\\"echo chat-ok\\",\\"description\\":\\"Print chat ok\\",\\"timeout_s\\":10}"}}]},
                        "finish_reason":"tool_calls"}],"usage":{"prompt_tokens":20,"completion_tokens":5}}
                        """;
            } else {
                body = """
                        {"id":"c2","model":"deepseek-flash","choices":[{"message":{"role":"assistant",
                        "content":"Chat done."},"finish_reason":"stop"}],"usage":{"prompt_tokens":40,"completion_tokens":7}}
                        """;
            }
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.setExecutor(Executors.newFixedThreadPool(2));
        server.start();
        try {
            Path home = temp.resolve("home");
            Path work = temp.resolve("work");
            Files.createDirectories(work);
            Files.createDirectories(home);
            Files.writeString(home.resolve("prompt.md"), "You are a coding agent. Context: {transcript_path}\n");
            AgentConfig cfg = new AgentConfig("deepseek-flash", AgentConfig.PROVIDER_CHAT,
                    "http://127.0.0.1:" + server.getAddress().getPort() + "/v1", "DEEPSEEK_API_KEY", null,
                    work, home, 120, 40_000, 10, null, 128_000, true, false, null, null,
                    Compaction.defaults(), Map.of("deepseek-flash", new Pricing(0.000001, 0.0000001, 0.000001, 0.000002)),
                    "test");
            AgentSession session = new AgentSession(cfg, "chat1", "chat test");
            session.runTurn("run echo");

            assertThat(session.meta().status).isEqualTo("done");
            assertThat(session.meta().finishSummary).isEqualTo("Chat done.");
            assertThat(session.transcriptText()).contains("chat-ok").contains("function_call_output");
            assertThat(session.meta().inputTokens).isEqualTo(60);
            assertThat(calls.get()).isEqualTo(2);
        } finally {
            server.stop(0);
        }
    }
}
