package dev.freehand.core;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The canonical transcript format: Responses-style items, which every provider adapts to on the way out. */
public final class Items {
    private Items() {
    }

    public static Map<String, Object> message(String role, String text) {
        Map<String, Object> part = new LinkedHashMap<>();
        part.put("type", "assistant".equals(role) ? "output_text" : "input_text");
        part.put("text", text == null ? "" : text);
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("type", "message");
        item.put("role", role);
        item.put("content", List.of(part));
        return item;
    }

    public static Map<String, Object> developer(String text) {
        return message("developer", text);
    }

    public static Map<String, Object> user(String text) {
        return message("user", text);
    }

    public static Map<String, Object> assistant(String text) {
        return message("assistant", text);
    }

    public static Map<String, Object> functionCall(String name, String arguments, String callId) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("type", "function_call");
        item.put("name", name);
        item.put("arguments", arguments == null ? "{}" : arguments);
        item.put("call_id", callId);
        return item;
    }

    public static Map<String, Object> functionOutput(String callId, String output) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("type", "function_call_output");
        item.put("call_id", callId);
        item.put("output", output == null ? "" : output);
        return item;
    }

    public static String type(Map<String, Object> item) {
        return String.valueOf(item.getOrDefault("type", ""));
    }

    public static String role(Map<String, Object> item) {
        return String.valueOf(item.getOrDefault("role", ""));
    }

    public static String textOf(Map<String, Object> item) {
        Object content = item.get("content");
        if (content instanceof String s) {
            return s;
        }
        if (content instanceof List<?> list) {
            StringBuilder sb = new StringBuilder();
            for (Object part : list) {
                if (part instanceof Map<?, ?> m) {
                    Object text = m.get("text");
                    if (text != null) {
                        sb.append(text);
                    }
                }
            }
            return sb.toString();
        }
        return "";
    }

    public static String textOfNode(JsonNode item) {
        if (item == null || item.isMissingNode()) {
            return "";
        }
        JsonNode content = item.get("content");
        if (content == null) {
            return "";
        }
        if (content.isTextual()) {
            return content.asText();
        }
        StringBuilder sb = new StringBuilder();
        if (content.isArray()) {
            for (JsonNode part : content) {
                JsonNode text = part.get("text");
                if (text != null) {
                    sb.append(text.asText());
                }
            }
        }
        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> fromNode(JsonNode node) {
        return Json.MAPPER.convertValue(node, LinkedHashMap.class);
    }

    public static List<Map<String, Object>> assistantTextAndCalls(String text, List<Map<String, Object>> calls) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (text != null && !text.isEmpty()) {
            out.add(assistant(text));
        }
        out.addAll(calls);
        return out;
    }
}
