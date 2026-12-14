package dev.freehand;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.freehand.config.AgentConfig;
import dev.freehand.config.Compaction;
import dev.freehand.config.Pricing;
import dev.freehand.core.Json;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

final class TestSupport {
    private TestSupport() {
    }

    static AgentConfig config(Path home, Path workdir, String apiBase) throws IOException {
        Files.createDirectories(home);
        Files.writeString(home.resolve("prompt.md"),
                "You are a coding agent. Editable context: {transcript_path}\n");
        return new AgentConfig("fake-model", AgentConfig.PROVIDER_RESPONSES, apiBase, "", null,
                workdir, home, 120, 40_000, 20, null, 200_000, true, true, "high", null,
                Compaction.defaults(),
                Map.of("fake-model", new Pricing(0.000001, 0.0000001, 0.000001, 0.000002)),
                "test");
    }

    static String sse(ObjectNode... events) {
        StringBuilder sb = new StringBuilder();
        for (ObjectNode event : events) {
            sb.append("data: ").append(Json.writeCompact(event)).append("\n\n");
        }
        return sb.toString();
    }

    static ObjectNode completed(String outputJson, int inputTokens, int outputTokens) {
        ObjectNode event = Json.obj();
        event.put("type", "response.completed");
        ObjectNode response = Json.obj();
        response.put("id", "resp_test");
        response.put("status", "completed");
        response.put("model", "fake-model");
        response.set("output", Json.parse(outputJson));
        ObjectNode usage = Json.obj();
        usage.put("input_tokens", inputTokens);
        usage.put("output_tokens", outputTokens);
        ObjectNode details = Json.obj();
        details.put("cached_tokens", 0);
        usage.set("input_tokens_details", details);
        response.set("usage", usage);
        event.set("response", response);
        return event;
    }

    static ObjectNode functionCallDone(int index, String command, String description, String callId) {
        ObjectNode event = Json.obj();
        event.put("type", "response.output_item.done");
        event.put("output_index", index);
        ObjectNode item = functionCallItem(command, description, callId);
        event.set("item", item);
        return event;
    }

    static ObjectNode functionCallItem(String command, String description, String callId) {
        ObjectNode item = Json.obj();
        item.put("type", "function_call");
        item.put("name", "bash");
        ObjectNode args = Json.obj();
        args.put("command", command);
        args.put("description", description);
        args.put("timeout_s", 10);
        item.put("arguments", Json.writeCompact(args));
        item.put("call_id", callId);
        return item;
    }

    static ObjectNode textDone(int index, String text) {
        ObjectNode event = Json.obj();
        event.put("type", "response.output_item.done");
        event.put("output_index", index);
        ObjectNode item = Json.obj();
        item.put("type", "message");
        item.put("role", "assistant");
        ArrayNode content = Json.arr();
        ObjectNode part = Json.obj();
        part.put("type", "output_text");
        part.put("text", text);
        content.add(part);
        item.set("content", content);
        event.set("item", item);
        return event;
    }

    static ObjectNode messageOutput(String text) {
        ObjectNode item = Json.obj();
        item.put("type", "message");
        item.put("role", "assistant");
        ArrayNode content = Json.arr();
        ObjectNode part = Json.obj();
        part.put("type", "output_text");
        part.put("text", text);
        content.add(part);
        item.set("content", content);
        ArrayNode output = Json.arr();
        output.add(item);
        return item;
    }

    static final class FakeServer implements AutoCloseable {
        private final HttpServer server;
        private final List<String> responses;
        final List<String> requests = Collections.synchronizedList(new ArrayList<>());
        private final AtomicInteger calls = new AtomicInteger();

        FakeServer(List<String> responses) throws IOException {
            this.responses = responses;
            this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            this.server.createContext("/v1/responses", this::handle);
            this.server.setExecutor(Executors.newFixedThreadPool(4));
            this.server.start();
        }

        private void handle(HttpExchange exchange) throws IOException {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            requests.add(body);
            int index = calls.getAndIncrement();
            String response = responses.get(Math.min(index, responses.size() - 1));
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(response.getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
        }

        String base() {
            return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
        }

        int calls() {
            return calls.get();
        }

        JsonNode request(int index) {
            return Json.parse(requests.get(index));
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}
