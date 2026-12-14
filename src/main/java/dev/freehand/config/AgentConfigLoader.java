package dev.freehand.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.freehand.core.Json;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** Reads ~/.freehand-java/config.json, writes a documented default on first run, then applies env overrides. */
public final class AgentConfigLoader {
    private AgentConfigLoader() {
    }

    public static AgentConfig load() {
        Path home = Path.of(env("FREEHAND_HOME", System.getProperty("user.home") + "/.freehand-java"));
        try {
            Files.createDirectories(home);
            Path file = home.resolve("config.json");
            if (!Files.exists(file)) {
                Files.writeString(file, defaultConfigJson(), StandardCharsets.UTF_8);
            }
            installPrompt(home);
            JsonNode root = Json.read(file);
            return fromJson(root, home);
        } catch (IOException e) {
            throw new IllegalStateException("cannot read Freehand config under " + home, e);
        }
    }

    private static AgentConfig fromJson(JsonNode root, Path home) {
        String provider = env("FREEHAND_PROVIDER", text(root, "provider", AgentConfig.PROVIDER_RESPONSES));
        String apiBase = env("FREEHAND_API_BASE", text(root, "api_base", defaultBase(provider)));
        String model = env("FREEHAND_MODEL", text(root, "model", defaultModel(provider)));
        String apiKeyEnv = text(root, "api_key_env", defaultKeyEnv(provider));
        String workdir = env("FREEHAND_WORKDIR", text(root, "workdir", "."));

        Compaction compaction = Compaction.defaults();
        JsonNode c = root.path("compaction");
        if (c.isObject()) {
            compaction = new Compaction(
                    bool(c, "enabled", false),
                    c.hasNonNull("threshold_tokens") ? integer(c, "threshold_tokens", null) : null,
                    integer(c, "reserve_tokens", 16_384),
                    integer(c, "keep_recent_tokens", 20_000));
        }

        Map<String, Pricing> pricing = new LinkedHashMap<>();
        JsonNode p = root.path("pricing_per_token");
        if (p.isObject()) {
            p.fields().forEachRemaining(e -> {
                JsonNode v = e.getValue();
                double input = v.path("input").asDouble(0);
                double cached = v.path("cached_input").asDouble(input);
                double write = v.path("cache_write").asDouble(input);
                double output = v.path("output").asDouble(0);
                pricing.put(e.getKey(), new Pricing(input, cached, write, output));
            });
        }

        return new AgentConfig(
                model,
                provider,
                apiBase,
                apiKeyEnv,
                text(root, "api_key", null),
                Path.of(workdir).toAbsolutePath().normalize(),
                home,
                integer(root, "bash_timeout_s", 120),
                integer(root, "tool_output_max_chars", 40_000),
                integer(root, "max_turns", 1_000),
                root.hasNonNull("max_cost_usd") ? root.get("max_cost_usd").asDouble() : null,
                root.hasNonNull("context_window") ? root.get("context_window").asInt() : null,
                bool(root, "status_line", true),
                bool(root, "stream", true),
                text(root, "reasoning_effort", "high"),
                root.hasNonNull("temperature") ? root.get("temperature").asDouble() : null,
                compaction,
                pricing,
                text(root, "web_title", "Freehand Java"));
    }

    private static void installPrompt(Path home) throws IOException {
        Path target = home.resolve("prompt.md");
        if (Files.exists(target)) {
            return;
        }
        try (InputStream in = AgentConfigLoader.class.getResourceAsStream("/prompt.md")) {
            if (in == null) {
                throw new IOException("prompt.md is missing from the jar");
            }
            Files.writeString(target, new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    public static String defaultConfigJson() {
        ObjectNode root = Json.obj();
        root.put("model", defaultModel(AgentConfig.PROVIDER_CHAT));
        root.put("provider", AgentConfig.PROVIDER_CHAT);
        root.put("api_base", defaultBase(AgentConfig.PROVIDER_CHAT));
        root.put("api_key_env", defaultKeyEnv(AgentConfig.PROVIDER_CHAT));
        root.put("workdir", ".");
        root.put("bash_timeout_s", 120);
        root.put("tool_output_max_chars", 40000);
        root.put("max_turns", 1000);
        root.putNull("max_cost_usd");
        root.put("context_window", 128000);
        root.put("status_line", true);
        root.put("stream", true);
        root.put("reasoning_effort", "high");
        root.set("compaction", Json.parse("""
                {"enabled": false, "threshold_tokens": null, "reserve_tokens": 16384, "keep_recent_tokens": 20000}
                """));
        root.set("pricing_per_token", Json.obj());
        root.put("web_title", "Freehand Java");
        return Json.write(root);
    }

    private static String defaultBase(String provider) {
        return switch (provider) {
            case AgentConfig.PROVIDER_ANTHROPIC -> "https://api.anthropic.com/v1";
            case AgentConfig.PROVIDER_CHAT -> "https://api.deepseek.com/v1";
            default -> "https://api.openai.com/v1";
        };
    }

    private static String defaultModel(String provider) {
        return switch (provider) {
            case AgentConfig.PROVIDER_ANTHROPIC -> "claude-opus-5-5";
            case AgentConfig.PROVIDER_CHAT -> "deepseek-flash";
            default -> "gpt-6-astra";
        };
    }

    private static String defaultKeyEnv(String provider) {
        return switch (provider) {
            case AgentConfig.PROVIDER_ANTHROPIC -> "ANTHROPIC_API_KEY";
            case AgentConfig.PROVIDER_CHAT -> "DEEPSEEK_API_KEY";
            default -> "OPENAI_API_KEY";
        };
    }

    private static String text(JsonNode node, String field, String fallback) {
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? fallback : v.asText(fallback);
    }

    private static int integer(JsonNode node, String field, Integer fallback) {
        JsonNode v = node.get(field);
        if (v == null || v.isNull()) {
            return fallback == null ? 0 : fallback;
        }
        return v.asInt(fallback == null ? 0 : fallback);
    }

    private static boolean bool(JsonNode node, String field, boolean fallback) {
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? fallback : v.asBoolean(fallback);
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
