package dev.freehand.core;

import java.util.LinkedHashMap;
import java.util.Map;

/** Durable session counters, mirroring FreeHand's meta.json. */
public final class SessionMeta {
    public int turn;
    public long t0 = System.currentTimeMillis();
    public String status = "idle";
    public String finishSummary;
    public long modelCalls;
    public long inputTokens;
    public long cachedTokens;
    public long cacheWriteTokens;
    public long outputTokens;
    public long reasoningTokens;
    public double costUsd;
    public boolean costKnown = true;
    public int lastContextTokens;
    public double modelLatencySeconds;
    public int toolCalls;
    public int bashCalls;
    public int transcriptEdits;
    public int restarts;
    public int crashes;
    public String transcriptSha = "";
    public String model = "";
    public String workdir = "";
    public String name = "";
    public long updatedAt = System.currentTimeMillis();

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("turn", turn);
        m.put("t0", t0 / 1000.0);
        m.put("status", status);
        m.put("finish_summary", finishSummary);
        m.put("model_calls", modelCalls);
        m.put("input_tokens", inputTokens);
        m.put("cached_tokens", cachedTokens);
        m.put("cache_write_tokens", cacheWriteTokens);
        m.put("output_tokens", outputTokens);
        m.put("reasoning_tokens", reasoningTokens);
        m.put("cost_usd", costUsd);
        m.put("cost_known", costKnown);
        m.put("last_context_tokens", lastContextTokens);
        m.put("model_latency_s", modelLatencySeconds);
        m.put("tool_calls", toolCalls);
        m.put("bash_calls", bashCalls);
        m.put("transcript_edits", transcriptEdits);
        m.put("restarts", restarts);
        m.put("crashes", crashes);
        m.put("transcript_sha", transcriptSha);
        m.put("model", model);
        m.put("workdir", workdir);
        m.put("name", name);
        m.put("updated_at", updatedAt / 1000.0);
        return m;
    }

    public static SessionMeta fromMap(Map<String, Object> m) {
        SessionMeta meta = new SessionMeta();
        meta.turn = integer(m.get("turn"));
        meta.t0 = (long) (number(m.get("t0"), System.currentTimeMillis() / 1000.0) * 1000);
        meta.status = String.valueOf(m.getOrDefault("status", "idle"));
        Object summary = m.get("finish_summary");
        meta.finishSummary = summary == null ? null : String.valueOf(summary);
        meta.modelCalls = integer(m.get("model_calls"));
        meta.inputTokens = integer(m.get("input_tokens"));
        meta.cachedTokens = integer(m.get("cached_tokens"));
        meta.cacheWriteTokens = integer(m.get("cache_write_tokens"));
        meta.outputTokens = integer(m.get("output_tokens"));
        meta.reasoningTokens = integer(m.get("reasoning_tokens"));
        meta.costUsd = number(m.get("cost_usd"), 0);
        meta.costKnown = !Boolean.FALSE.equals(m.get("cost_known"));
        meta.lastContextTokens = integer(m.get("last_context_tokens"));
        meta.modelLatencySeconds = number(m.get("model_latency_s"), 0);
        meta.toolCalls = integer(m.get("tool_calls"));
        meta.bashCalls = integer(m.get("bash_calls"));
        meta.transcriptEdits = integer(m.get("transcript_edits"));
        meta.restarts = integer(m.get("restarts"));
        meta.crashes = integer(m.get("crashes"));
        meta.transcriptSha = String.valueOf(m.getOrDefault("transcript_sha", ""));
        meta.model = String.valueOf(m.getOrDefault("model", ""));
        meta.workdir = String.valueOf(m.getOrDefault("workdir", ""));
        meta.name = String.valueOf(m.getOrDefault("name", ""));
        meta.updatedAt = (long) (number(m.get("updated_at"), 0) * 1000);
        return meta;
    }

    private static int integer(Object value) {
        return value instanceof Number n ? n.intValue() : 0;
    }

    private static double number(Object value, double fallback) {
        return value instanceof Number n ? n.doubleValue() : fallback;
    }
}
