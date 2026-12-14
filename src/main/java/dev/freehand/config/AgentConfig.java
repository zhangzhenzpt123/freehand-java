package dev.freehand.config;

import java.nio.file.Path;
import java.util.Map;

/**
 * Runtime configuration, deliberately close to FreeHand's config.json (snake_case on disk, a typed record in Java).
 */
public record AgentConfig(
        String model,
        String provider,
        String apiBase,
        String apiKeyEnv,
        String apiKey,
        Path workdir,
        Path home,
        int bashTimeoutSeconds,
        int toolOutputMaxChars,
        int maxTurns,
        Double maxCostUsd,
        Integer contextWindow,
        boolean statusLine,
        boolean stream,
        String reasoningEffort,
        Double temperature,
        Compaction compaction,
        Map<String, Pricing> pricing,
        String webTitle
) {
    public static final String PROVIDER_RESPONSES = "openai-responses";
    public static final String PROVIDER_CHAT = "openai-chat";
    public static final String PROVIDER_ANTHROPIC = "anthropic";

    public Path sessionsDir() {
        return home.resolve("sessions");
    }

    public Path promptFile() {
        return home.resolve("prompt.md");
    }

    /** The secret for the next request: the named variable first, then the provider's conventional variable. */
    public String resolveApiKey() {
        if (apiKeyEnv != null && !apiKeyEnv.isBlank()) {
            String value = System.getenv(apiKeyEnv);
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        String fallback = switch (provider) {
            case PROVIDER_ANTHROPIC -> env("ANTHROPIC_API_KEY");
            case PROVIDER_CHAT -> apiBase != null && apiBase.contains("deepseek")
                    ? first(env("DEEPSEEK_API_KEY"), env("OPENAI_API_KEY"))
                    : first(env("OPENAI_API_KEY"), env("DEEPSEEK_API_KEY"));
            default -> env("OPENAI_API_KEY");
        };
        if (fallback != null) {
            return fallback;
        }
        return apiKey == null || apiKey.isBlank() ? null : apiKey;
    }

    public boolean hasApiKey() {
        return resolveApiKey() != null;
    }

    private static String env(String name) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? null : value;
    }

    private static String first(String a, String b) {
        return a != null ? a : b;
    }

    public Pricing pricingFor(String requestedModel) {
        if (pricing == null) {
            return null;
        }
        Pricing exact = pricing.get(requestedModel);
        if (exact != null) {
            return exact;
        }
        String base = requestedModel == null ? "" : requestedModel.substring(requestedModel.lastIndexOf('/') + 1);
        return pricing.get(base);
    }

    /** Token budget at which the last-resort compactor runs, or null when no window is known and compaction is off. */
    public Integer contextLimit() {
        Integer fixed = compaction == null ? null : compaction.thresholdTokens();
        if (contextWindow != null && contextWindow > 0) {
            int reserve = compaction == null ? 16_384 : compaction.reserveTokens();
            int limit = Math.max(1, contextWindow - reserve);
            return fixed == null ? limit : Math.min(fixed, limit);
        }
        return compaction != null && compaction.enabled() ? fixed : null;
    }

    public AgentConfig withWorkdir(Path newWorkdir) {
        return new AgentConfig(model, provider, apiBase, apiKeyEnv, apiKey, newWorkdir, home, bashTimeoutSeconds,
                toolOutputMaxChars, maxTurns, maxCostUsd, contextWindow, statusLine, stream, reasoningEffort,
                temperature, compaction, pricing, webTitle);
    }

    public AgentConfig withProvider(String newProvider, String newBase) {
        return new AgentConfig(model, newProvider, newBase, apiKeyEnv, apiKey, workdir, home, bashTimeoutSeconds,
                toolOutputMaxChars, maxTurns, maxCostUsd, contextWindow, statusLine, stream, reasoningEffort,
                temperature, compaction, pricing, webTitle);
    }
}
