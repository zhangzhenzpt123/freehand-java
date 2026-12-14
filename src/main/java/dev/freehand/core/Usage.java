package dev.freehand.core;

public record Usage(int inputTokens, int cachedTokens, int cacheWriteTokens, int outputTokens,
                    int reasoningTokens, Double reportedCost) {
    public static Usage empty() {
        return new Usage(0, 0, 0, 0, 0, null);
    }

    public Usage plus(Usage other) {
        return new Usage(inputTokens + other.inputTokens, cachedTokens + other.cachedTokens,
                cacheWriteTokens + other.cacheWriteTokens, outputTokens + other.outputTokens,
                reasoningTokens + other.reasoningTokens,
                reportedCost != null || other.reportedCost != null
                        ? (reportedCost == null ? 0 : reportedCost) + (other.reportedCost == null ? 0 : other.reportedCost)
                        : null);
    }
}
