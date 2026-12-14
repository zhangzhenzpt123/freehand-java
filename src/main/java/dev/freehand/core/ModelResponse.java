package dev.freehand.core;

import java.util.List;
import java.util.Map;

/**
 * One assistant response, normalized into the canonical transcript format:
 * message items plus function_call items, in the order the model produced them.
 */
public record ModelResponse(
        List<Map<String, Object>> items,
        String text,
        Usage usage,
        String status,
        String model,
        List<String> steered
) {
    public ModelResponse {
        items = items == null ? List.of() : List.copyOf(items);
        text = text == null ? "" : text;
        usage = usage == null ? Usage.empty() : usage;
        status = status == null ? "completed" : status;
        steered = steered == null ? List.of() : List.copyOf(steered);
    }

    public boolean incomplete() {
        return "incomplete".equals(status);
    }
}
