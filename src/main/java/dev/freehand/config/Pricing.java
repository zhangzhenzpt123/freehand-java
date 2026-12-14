package dev.freehand.config;

/** USD per token. */
public record Pricing(double input, double cachedInput, double cacheWrite, double output) {
    public static Pricing of(double inputPerMillion, double cachedPerMillion, double outputPerMillion) {
        return new Pricing(inputPerMillion / 1_000_000d, cachedPerMillion / 1_000_000d,
                inputPerMillion / 1_000_000d, outputPerMillion / 1_000_000d);
    }
}
