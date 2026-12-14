package dev.freehand.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.freehand.config.AgentConfig;
import dev.freehand.core.Items;
import dev.freehand.core.Json;
import dev.freehand.core.ModelException;
import dev.freehand.core.ModelResponse;
import dev.freehand.core.StreamListener;
import dev.freehand.core.Usage;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * OpenAI Responses API. This is FreeHand's native shape, so the canonical transcript is sent almost unchanged.
 * Streaming is aggregated back into one response: the UI sees deltas, the loop sees a complete item list.
 */
public final class OpenAiResponsesProvider implements Provider {
    @Override
    public String id() {
        return AgentConfig.PROVIDER_RESPONSES;
    }

    @Override
    public ModelResponse complete(AgentConfig cfg, String instructions, List<Map<String, Object>> items,
                                  List<Map<String, Object>> tools, String sessionId, StreamListener listener)
            throws ModelException, IOException, InterruptedException {
        ObjectNode body = Json.obj();
        body.put("model", cfg.model());
        body.put("store", false);
        if (instructions != null && !instructions.isBlank()) {
            body.put("instructions", instructions);
        }
        body.set("input", Json.MAPPER.valueToTree(items));
        body.set("tools", Json.MAPPER.valueToTree(tools));
        if (cfg.reasoningEffort() != null && !cfg.reasoningEffort().isBlank()) {
            ObjectNode reasoning = Json.obj();
            reasoning.put("effort", cfg.reasoningEffort());
            body.set("reasoning", reasoning);
        }
        if (cfg.temperature() != null) {
            body.put("temperature", cfg.temperature());
        }
        if (sessionId != null && !sessionId.isBlank()) {
            body.put("prompt_cache_key", sessionId);
        }
        boolean stream = cfg.stream();
        body.put("stream", stream);

        HttpRequest request = Http.builder(cfg.apiBase(), "responses", cfg.resolveApiKey(), null)
                .header("accept", stream ? "text/event-stream" : "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(Json.writeCompact(body), StandardCharsets.UTF_8))
                .build();

        if (!stream) {
            return parseResponse(Http.json(request));
        }
        return streamResponse(request, listener);
    }

    private ModelResponse streamResponse(HttpRequest request, StreamListener listener)
            throws ModelException, IOException, InterruptedException {
        InputStream raw = Http.stream(request);
        listener.onOpen(raw);
        Map<Integer, JsonNode> done = new LinkedHashMap<>();
        StringBuilder text = new StringBuilder();
        JsonNode completed = null;
        String failure = null;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(raw, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.startsWith("data:")) {
                    continue;
                }
                String payload = line.substring(5).trim();
                if (payload.isEmpty() || payload.equals("[DONE]")) {
                    continue;
                }
                JsonNode event;
                try {
                    event = Json.parse(payload);
                } catch (RuntimeException malformed) {
                    continue;
                }
                String type = event.path("type").asText("");
                listener.onEvent(type, event);
                switch (type) {
                    case "response.output_text.delta" -> {
                        String delta = event.path("delta").asText("");
                        text.append(delta);
                        listener.onTextDelta(delta);
                    }
                    case "response.reasoning_summary_text.delta" ->
                            listener.onReasoningDelta(event.path("delta").asText(""));
                    case "response.output_item.done" -> {
                        if (event.has("item")) {
                            done.put(event.path("output_index").asInt(0), event.get("item"));
                        }
                    }
                    case "response.completed", "response.incomplete" -> completed = event.get("response");
                    case "response.failed" -> failure = event.path("response").path("error").toString();
                    case "error" -> failure = event.path("error").toString();
                    default -> {
                        // Event types we do not need (created, in_progress, content_part.*) are ignored.
                    }
                }
                if (type.equals("response.completed") || type.equals("response.incomplete")) {
                    break;
                }
            }
        } finally {
            try {
                raw.close();
            } catch (IOException ignored) {
                // already closed
            }
        }
        if (completed != null) {
            return parseResponse(completed);
        }
        if (failure != null) {
            throw Http.error(500, failure);
        }
        List<Map<String, Object>> items = new ArrayList<>();
        done.keySet().stream().sorted().forEach(k -> items.add(Items.fromNode(done.get(k))));
        if (items.isEmpty() && text.isEmpty()) {
            throw new ModelException(200, "the API stream ended without a response");
        }
        if (text.length() > 0 && items.stream().noneMatch(i -> Items.type(i).equals("message"))) {
            items.add(Items.assistant(text.toString()));
        }
        return new ModelResponse(items, text.toString(), Usage.empty(), "completed", null, List.of());
    }

    private ModelResponse parseResponse(JsonNode response) throws ModelException {
        if (response == null || response.isMissingNode()) {
            throw new ModelException(200, "empty response");
        }
        if (response.has("error") && !response.get("error").isNull()) {
            throw Http.error(500, response.get("error").toString());
        }
        List<Map<String, Object>> items = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        JsonNode output = response.path("output");
        if (output.isArray()) {
            for (JsonNode item : output) {
                String type = item.path("type").asText("");
                if (type.equals("message")) {
                    String content = Items.textOfNode(item);
                    if (item.path("role").asText("assistant").equals("assistant")) {
                        text.append(content);
                        items.add(Items.assistant(content));
                    }
                } else if (type.equals("function_call")) {
                    items.add(Items.functionCall(item.path("name").asText(""),
                            item.path("arguments").asText("{}"), item.path("call_id").asText("")));
                }
                // reasoning / web_search_call and other hosted items are intentionally not carried forward.
            }
        }
        String status = response.path("status").asText("completed");
        if (response.hasNonNull("incomplete_details")) {
            status = "incomplete";
        }
        return new ModelResponse(items, text.toString(), usage(response.path("usage")), status,
                response.path("model").asText(null), List.of());
    }

    private Usage usage(JsonNode u) {
        if (u == null || u.isMissingNode()) {
            return Usage.empty();
        }
        int input = u.path("input_tokens").asInt(0);
        int cached = u.path("input_tokens_details").path("cached_tokens").asInt(0);
        int written = u.path("input_tokens_details").path("cache_write_tokens").asInt(0);
        int output = u.path("output_tokens").asInt(0);
        int reasoning = u.path("output_tokens_details").path("reasoning_tokens").asInt(0);
        Double cost = u.hasNonNull("cost_usd") ? u.get("cost_usd").asDouble() : null;
        return new Usage(input, cached, written, output, reasoning, cost);
    }
}
