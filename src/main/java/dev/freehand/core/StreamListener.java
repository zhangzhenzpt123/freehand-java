package dev.freehand.core;

import com.fasterxml.jackson.databind.JsonNode;

/** Sees the provider's stream: deltas for the human display, plus raw events for tracing. */
public interface StreamListener {
    StreamListener NOOP = new StreamListener() {
    };

    default void onTextDelta(String delta) {
    }

    default void onReasoningDelta(String delta) {
    }

    default void onEvent(String type, JsonNode data) {
    }

    /** Lets the session close the socket when the person cancels, even while the model is silent. */
    default void onOpen(java.io.Closeable stream) {
    }
}
