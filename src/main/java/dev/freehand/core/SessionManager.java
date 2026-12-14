package dev.freehand.core;

import dev.freehand.config.AgentConfig;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/** Creates and finds sessions; each one is a directory, so the filesystem is the database. */
@Service
public class SessionManager {
    private static final SecureRandom RANDOM = new SecureRandom();
    private final AgentConfig cfg;
    private final ConcurrentHashMap<String, AgentSession> live = new ConcurrentHashMap<>();

    public SessionManager(AgentConfig cfg) {
        this.cfg = cfg;
        try {
            Files.createDirectories(cfg.sessionsDir());
        } catch (IOException e) {
            throw new IllegalStateException("cannot create " + cfg.sessionsDir(), e);
        }
    }

    public AgentConfig config() {
        return cfg;
    }

    public AgentSession create(String name, Path workdir) {
        String id = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + "-"
                + HexFormat.of().formatHex(randomBytes(3));
        AgentConfig sessionCfg = workdir == null ? cfg : cfg.withWorkdir(workdir.toAbsolutePath().normalize());
        if (name == null || name.isBlank()) {
            Path base = sessionCfg.workdir().getFileName();
            name = (base == null ? "session" : base.toString()) + " · "
                    + LocalDateTime.now().format(DateTimeFormatter.ofPattern("MM-dd HH:mm"));
        }
        AgentSession session = new AgentSession(sessionCfg, id, name);
        live.put(id, session);
        return session;
    }

    public AgentSession get(String id) {
        validate(id);
        return live.computeIfAbsent(id, key -> {
            Path dir = cfg.sessionsDir().resolve(key);
            if (!Files.isDirectory(dir)) {
                throw new SessionNotFound(key);
            }
            String name = null;
            Path workdir = null;
            try {
                Path meta = dir.resolve(".state/meta.json");
                if (Files.exists(meta)) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> raw = Json.MAPPER.readValue(Files.readString(meta), Map.class);
                    Object n = raw.get("name");
                    name = n == null || String.valueOf(n).isBlank() ? null : String.valueOf(n);
                    Object w = raw.get("workdir");
                    if (w != null && !String.valueOf(w).isBlank()) {
                        workdir = Path.of(String.valueOf(w));
                    }
                }
            } catch (Exception ignored) {
                // the directory name still identifies it; the config workdir remains the fallback
            }
            AgentConfig sessionCfg = workdir == null ? cfg : cfg.withWorkdir(workdir);
            return new AgentSession(sessionCfg, key, name);
        });
    }

    public List<Map<String, Object>> list() {
        List<Map<String, Object>> out = new ArrayList<>();
        try (Stream<Path> dirs = Files.list(cfg.sessionsDir())) {
            dirs.filter(Files::isDirectory).forEach(dir -> {
                String id = dir.getFileName().toString();
                SessionMeta meta;
                AgentSession session = live.get(id);
                if (session != null) {
                    meta = session.meta();
                } else {
                    try {
                        Path file = dir.resolve(".state/meta.json");
                        if (!Files.exists(file)) {
                            meta = new SessionMeta();
                        } else {
                            @SuppressWarnings("unchecked")
                            Map<String, Object> raw = Json.MAPPER.readValue(Files.readString(file), Map.class);
                            meta = SessionMeta.fromMap(raw);
                        }
                    } catch (Exception e) {
                        meta = new SessionMeta();
                    }
                }
                out.add(Map.of(
                        "id", id,
                        "name", meta.name == null || meta.name.isBlank() ? id : meta.name,
                        "workdir", meta.workdir == null ? "" : meta.workdir,
                        "model", meta.model == null ? "" : meta.model,
                        "status", session != null && session.isRunning() ? "running" : meta.status,
                        "turn", meta.turn,
                        "context_tokens", meta.lastContextTokens,
                        "cost_usd", meta.costUsd,
                        "updated_at", meta.updatedAt / 1000.0));
            });
        } catch (IOException e) {
            throw new IllegalStateException("cannot list sessions", e);
        }
        out.sort(Comparator.comparingDouble((Map<String, Object> m) -> (double) m.get("updated_at")).reversed());
        return out;
    }

    public boolean exists(String id) {
        validate(id);
        return live.containsKey(id) || Files.isDirectory(cfg.sessionsDir().resolve(id));
    }

    private static byte[] randomBytes(int n) {
        byte[] bytes = new byte[n];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    private static void validate(String id) {
        if (id == null || !id.matches("[A-Za-z0-9._-]{1,120}")) {
            throw new IllegalArgumentException("invalid session id");
        }
    }

    public static final class SessionNotFound extends RuntimeException {
        public SessionNotFound(String id) {
            super("no such session: " + id);
        }
    }
}
