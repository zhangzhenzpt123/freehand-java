package dev.freehand.provider;

import dev.freehand.config.AgentConfig;

public final class ProviderFactory {
    private ProviderFactory() {
    }

    public static Provider create(String id) {
        return switch (id) {
            case AgentConfig.PROVIDER_CHAT -> new OpenAiChatProvider();
            case AgentConfig.PROVIDER_ANTHROPIC -> new AnthropicProvider();
            default -> new OpenAiResponsesProvider();
        };
    }

    public static String defaultBase(String id) {
        return switch (id) {
            case AgentConfig.PROVIDER_ANTHROPIC -> "https://api.anthropic.com/v1";
            default -> "https://api.openai.com/v1";
        };
    }
}
