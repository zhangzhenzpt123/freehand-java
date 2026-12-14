package dev.freehand.provider;

import dev.freehand.config.AgentConfig;
import dev.freehand.core.ModelException;
import dev.freehand.core.ModelResponse;
import dev.freehand.core.StreamListener;

import java.io.IOException;
import java.util.List;
import java.util.Map;

public interface Provider {
    String id();

    /**
     * A stateless call: the whole transcript is sent every time, exactly like FreeHand's loop.
     *
     * @param instructions the ~200-word runtime description (system prompt)
     * @param items        canonical transcript items
     * @param tools        canonical tool specs (Responses format: type=function, name, description, parameters)
     */
    ModelResponse complete(AgentConfig cfg, String instructions, List<Map<String, Object>> items,
                           List<Map<String, Object>> tools, String sessionId, StreamListener listener)
            throws ModelException, IOException, InterruptedException;
}
