package dev.freehand.core;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Iterator;
import java.util.Map;

/**
 * Character-based estimate, the same fallback FreeHand uses between API reports: roughly four characters per token.
 * Images cost a flat 4800 tokens, which is also how the original harness budgets them.
 */
public final class TokenEstimator {
    private static final int IMAGE_TOKENS = 4800;

    private TokenEstimator() {
    }

    public static int estimate(Object value) {
        return (chars(value) + 3) / 4;
    }

    private static int chars(Object value) {
        if (value == null) {
            return 0;
        }
        if (value instanceof String s) {
            return s.length();
        }
        if (value instanceof JsonNode node) {
            if (node.isTextual()) {
                return node.asText().length();
            }
            if (node.isArray()) {
                int sum = 0;
                for (JsonNode child : node) {
                    sum += chars(child);
                }
                return sum;
            }
            if (node.isObject()) {
                String type = node.path("type").asText("");
                if (type.equals("image") || type.equals("input_image") || type.equals("image_url")) {
                    return IMAGE_TOKENS * 4;
                }
                int sum = 0;
                Iterator<Map.Entry<String, JsonNode>> it = node.fields();
                while (it.hasNext()) {
                    Map.Entry<String, JsonNode> e = it.next();
                    if (e.getKey().equals("id") || e.getKey().equals("signature")
                            || e.getKey().equals("encrypted_content") || e.getKey().equals("thought_signature")) {
                        continue;
                    }
                    sum += chars(e.getValue());
                }
                return sum;
            }
            return node.toString().length();
        }
        if (value instanceof Iterable<?> list) {
            int sum = 0;
            for (Object child : list) {
                sum += chars(child);
            }
            return sum;
        }
        if (value instanceof Map<?, ?> map) {
            int sum = 0;
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (!String.valueOf(e.getKey()).equals("id") && !String.valueOf(e.getKey()).equals("signature")) {
                    sum += chars(e.getValue());
                }
            }
            return sum;
        }
        return String.valueOf(value).length();
    }
}
