package dev.freehand.config;

/**
 * Compaction is off by default, as in FreeHand. It then survives only as a last-resort fallback at the window's edge.
 */
public record Compaction(boolean enabled, Integer thresholdTokens, int reserveTokens, int keepRecentTokens) {
    public static Compaction defaults() {
        return new Compaction(false, null, 16_384, 20_000);
    }
}
