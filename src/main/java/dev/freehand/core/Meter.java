package dev.freehand.core;

import java.util.Locale;

/**
 * The model-facing meter: after every turn it sees context size, lifetime tokens with the cached share, cost and time.
 * This is the one piece of runtime feedback FreeHand keeps, and it is descriptive, not prescriptive.
 */
public record Meter(int turn, int contextTokens, Integer window, long inputTokens, long cachedTokens,
                    long outputTokens, double costUsd, boolean costKnown, double elapsedSeconds) {
    public String line() {
        String cost = costKnown ? String.format(Locale.ROOT, " | $%.2f", costUsd) : "";
        String limit = window != null && window > 0 ? String.format(Locale.ROOT, " / %,d", window) : "";
        return String.format(Locale.ROOT,
                "[harness] turn %d | context %,d%s tokens | total in %,d (cached %,d) out %,d%s | %.1f min elapsed",
                turn, contextTokens, limit, inputTokens, cachedTokens, outputTokens, cost, elapsedSeconds / 60.0);
    }

    public double contextFraction() {
        if (window == null || window <= 0) {
            return 0;
        }
        return Math.min(1.0, Math.max(0.0, (double) contextTokens / window));
    }
}
