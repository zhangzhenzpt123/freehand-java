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

/** Anthropic Messages API, adapted from the canonical transcript into content blocks. */
public final class AnthropicProvider implements Provider {
    private static final String VERSION = "2023-06-01";

    @Override
    public String id() {
        return AgentConfig.PROVIDER_ANTHROPIC;
    }

    @Override
    public ModelResponse complete(AgentConfig cfg, String instructions, List<Map<String, Object>> items,
                                  List<Map<String, Object>> tools, String sessionId, StreamListener listener)
            throws ModelException, IOException, InterruptedException {
        ObjectNode body = Json.obj();
        body.put("model", cfg.model());
        body.put("max_tokens", 8192);
        String system = system(instructions, items);
        if (!system.isBlank()) {
            body.put("system", system);
        }
        body.set("messages", convert(items));
        if (tools != null && !tools.isEmpty()) {
            body.set("tools", anthropicTools(tools));
        }
        if (cfg.temperature() != null) {
            body.put("temperature", cfg.temperature());
        }

        HttpRequest request = Http.builder(cfg.apiBase(), "messages", null,
                Map.of("x-api-key", cfg.resolveApiKey() == null ? "" : cfg.resolveApiKey(),
                        "anthropic-version", VERSION))
                .POST(HttpRequest.BodyPublishers.ofString(Json.writeCompact(body), StandardCharsets.UTF_8))
                .build();
        return parseResponse(Http.json(request));
    }

    private String system(String instructions, List<Map<String, Object>> items) {
        StringBuilder sb = new StringBuilder(instructions == null ? "" : instructions);
        for (Map<String, Object> item : items) {
            if (!Items.type(item).equals("message") || !Items.role(item).equals("developer")) {
                break;   // only the leading context is hoisted; later notes stay in the conversation
            }
            if (!sb.isEmpty()) {
                sb.append("\n\n");
            }
            sb.append(Items.textOf(item));
        }
        return sb.toString();
    }

    private ArrayNode convert(List<Map<String, Object>> items) {
        ArrayNode out = Json.arr();
        for (Map<String, Object> item : items) {
            String type = Items.type(item);
            if (type.equals("message")) {
                String role = Items.role(item);
                boolean note = role.equals("developer");
                addBlock(out, role.equals("assistant") ? "assistant" : "user",
                        textBlock(note ? "[harness] " + Items.textOf(item) : Items.textOf(item)));
            } else if (type.equals("function_call")) {
                ObjectNode block = Json.obj();
                block.put("type", "tool_use");
                block.put("id", String.valueOf(item.getOrDefault("call_id", "toolu_" + UUID.randomUUID())));
                block.put("name", String.valueOf(item.getOrDefault("name", "")));
                block.set("input", parseInput(String.valueOf(item.getOrDefault("arguments", "{}"))));
                addBlock(out, "assistant", block);
            } else if (type.equals("function_call_output")) {
                ObjectNode block = Json.obj();
                block.put("type", "tool_result");
                block.put("tool_use_id", String.valueOf(item.getOrDefault("call_id", "")));
                block.put("content", String.valueOf(item.getOrDefault("output", "")));
                addBlock(out, "user", block);
            }
        }
        // Anthropic requires the first message to be user.
        if (!out.isEmpty() && out.get(0).path("role").asText().equals("assistant")) {
            ArrayNode fixed = Json.arr();
            ObjectNode user = Json.obj();
            user.put("role", "user");
            user.set("content", Json.arr().add(textBlock("(continued)")));
            fixed.add(user);
            fixed.addAll(out);
            return fixed;
        }
        return out;
    }

    private ObjectNode textBlock(String text) {
        ObjectNode block = Json.obj();
        block.put("type", "text");
        block.put("text", text);
        return block;
    }

    private void addBlock(ArrayNode messages, String role, ObjectNode block) {
        if (!messages.isEmpty() && messages.get(messages.size() - 1).path("role").asText().equals(role)) {
            ((ArrayNode) messages.get(messages.size() - 1).get("content")).add(block);
        } else {
            ObjectNode message = Json.obj();
            message.put("role", role);
            message.set("content", Json.arr().add(block));
            messages.add(message);
        }
    }

    private JsonNode parseInput(String arguments) {
        try {
            return Json.parse(arguments);
        } catch (RuntimeException e) {
            return Json.obj();
        }
    }

    private ArrayNode anthropicTools(List<Map<String, Object>> tools) {
        ArrayNode out = Json.arr();
        for (Map<String, Object> tool : tools) {
            ObjectNode t = Json.obj();
            t.put("name", String.valueOf(tool.getOrDefault("name", "")));
            t.put("description", String.valueOf(tool.getOrDefault("description", "")));
            t.set("input_schema", Json.MAPPER.valueToTree(tool.get("parameters")));
            out.add(t);
        }
        return out;
    }

    private ModelResponse parseResponse(JsonNode response) throws ModelException {
        if (response.has("error") && !response.get("error").isNull()) {
            throw Http.error(500, response.get("error").toString());
        }
        List<Map<String, Object>> items = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        JsonNode content = response.path("content");
        if (content.isArray()) {
            for (JsonNode block : content) {
                String type = block.path("type").asText("");
                if (type.equals("text")) {
                    text.append(block.path("text").asText(""));
                } else if (type.equals("tool_use")) {
                    items.add(Items.functionCall(block.path("name").asText(""),
                            Json.writeCompact(block.path("input")), block.path("id").asText("")));
                }
            }
        }
        if (!text.isEmpty()) {
            items.add(0, Items.assistant(text.toString()));
        }
        String stop = response.path("stop_reason").asText("end_turn");
        String status = "max_tokens".equals(stop) ? "incomplete" : "completed";
        JsonNode u = response.path("usage");
        Usage usage = new Usage(
                u.path("input_tokens").asInt(0),
                u.path("cache_read_input_tokens").asInt(0),
                u.path("cache_creation_input_tokens").asInt(0),
                u.path("output_tokens").asInt(0),
                0,
                u.hasNonNull("cost_usd") ? u.get("cost_usd").asDouble() : null);
        return new ModelResponse(items, text.toString(), usage, status, response.path("model").asText(null), List.of());
    }
}
