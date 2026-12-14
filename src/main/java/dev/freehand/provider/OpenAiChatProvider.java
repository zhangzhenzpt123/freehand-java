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

import java.io.IOException;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Any OpenAI-compatible Chat Completions endpoint (OpenAI, OpenRouter, LiteLLM, Ollama, vLLM, DeepSeek, ...).
 * The canonical transcript is folded into role messages here.
 */
public final class OpenAiChatProvider implements Provider {
    @Override
    public String id() {
        return AgentConfig.PROVIDER_CHAT;
    }

    @Override
    public ModelResponse complete(AgentConfig cfg, String instructions, List<Map<String, Object>> items,
                                  List<Map<String, Object>> tools, String sessionId, StreamListener listener)
            throws ModelException, IOException, InterruptedException {
        ObjectNode body = Json.obj();
        body.put("model", cfg.model());
        body.put("stream", false);
        if (cfg.temperature() != null) {
            body.put("temperature", cfg.temperature());
        }
        ArrayNode messages = Json.arr();
        if (instructions != null && !instructions.isBlank()) {
            ObjectNode system = Json.obj();
            system.put("role", "system");
            system.put("content", instructions);
            messages.add(system);
        }
        messages.addAll(convert(items));
        body.set("messages", messages);
        if (tools != null && !tools.isEmpty()) {
            body.set("tools", chatTools(tools));
        }

        HttpRequest request = Http.builder(cfg.apiBase(), "chat/completions", cfg.resolveApiKey(), null)
                .POST(HttpRequest.BodyPublishers.ofString(Json.writeCompact(body), StandardCharsets.UTF_8))
                .build();
        JsonNode response = Http.json(request);
        return parseResponse(response);
    }

    private ArrayNode convert(List<Map<String, Object>> items) {
        ArrayNode out = Json.arr();
        for (Map<String, Object> item : items) {
            String type = Items.type(item);
            if (type.equals("function_call")) {
                ObjectNode msg = lastAssistantWithToolCalls(out);
                if (msg == null) {
                    msg = Json.obj();
                    msg.put("role", "assistant");
                    msg.putNull("content");
                    msg.set("tool_calls", Json.arr());
                    out.add(msg);
                }
                ObjectNode call = Json.obj();
                call.put("id", String.valueOf(item.getOrDefault("call_id", "call_" + UUID.randomUUID())));
                call.put("type", "function");
                ObjectNode fn = Json.obj();
                fn.put("name", String.valueOf(item.getOrDefault("name", "")));
                fn.put("arguments", String.valueOf(item.getOrDefault("arguments", "{}")));
                call.set("function", fn);
                ((ArrayNode) msg.get("tool_calls")).add(call);
            } else if (type.equals("function_call_output")) {
                ObjectNode msg = Json.obj();
                msg.put("role", "tool");
                msg.put("tool_call_id", String.valueOf(item.getOrDefault("call_id", "")));
                msg.put("content", String.valueOf(item.getOrDefault("output", "")));
                out.add(msg);
            } else if (type.equals("message")) {
                String role = Items.role(item);
                String mapped = role.equals("assistant") ? "assistant" : "user";
                ObjectNode msg = Json.obj();
                msg.put("role", mapped);
                msg.put("content", role.equals("developer") ? "[harness] " + Items.textOf(item) : Items.textOf(item));
                out.add(msg);
            }
        }
        return out;
    }

    private ObjectNode lastAssistantWithToolCalls(ArrayNode messages) {
        if (messages.isEmpty()) {
            return null;
        }
        JsonNode last = messages.get(messages.size() - 1);
        if ("assistant".equals(last.path("role").asText()) && last.has("tool_calls")) {
            return (ObjectNode) last;
        }
        return null;
    }

    private ArrayNode chatTools(List<Map<String, Object>> tools) {
        ArrayNode out = Json.arr();
        for (Map<String, Object> tool : tools) {
            ObjectNode t = Json.obj();
            t.put("type", "function");
            ObjectNode fn = Json.obj();
            fn.put("name", String.valueOf(tool.getOrDefault("name", "")));
            fn.put("description", String.valueOf(tool.getOrDefault("description", "")));
            fn.set("parameters", Json.MAPPER.valueToTree(tool.get("parameters")));
            t.set("function", fn);
            out.add(t);
        }
        return out;
    }

    private ModelResponse parseResponse(JsonNode response) throws ModelException {
        if (response.has("error") && !response.get("error").isNull()) {
            throw Http.error(500, response.get("error").toString());
        }
        JsonNode choice = response.path("choices").path(0);
        if (choice.isMissingNode()) {
            throw new ModelException(200, "the API returned no choices: " + response);
        }
        JsonNode message = choice.path("message");
        String text = message.path("content").asText("");
        List<Map<String, Object>> items = new ArrayList<>();
        if (!text.isEmpty()) {
            items.add(Items.assistant(text));
        }
        JsonNode calls = message.path("tool_calls");
        if (calls.isArray()) {
            for (JsonNode call : calls) {
                JsonNode fn = call.path("function");
                items.add(Items.functionCall(fn.path("name").asText(""), fn.path("arguments").asText("{}"),
                        call.path("id").asText("call_" + UUID.randomUUID())));
            }
        }
        String finish = choice.path("finish_reason").asText("stop");
        String status = "length".equals(finish) ? "incomplete" : "completed";
        JsonNode u = response.path("usage");
        Usage usage = new Usage(
                u.path("prompt_tokens").asInt(0),
                u.path("prompt_tokens_details").path("cached_tokens").asInt(0),
                0,
                u.path("completion_tokens").asInt(0),
                u.path("completion_tokens_details").path("reasoning_tokens").asInt(0),
                u.hasNonNull("cost_usd") ? u.get("cost_usd").asDouble() : null);
        return new ModelResponse(items, text, usage, status, response.path("model").asText(null), List.of());
    }
}
