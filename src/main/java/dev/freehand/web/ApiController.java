package dev.freehand.web;

import dev.freehand.config.AgentConfig;
import dev.freehand.core.AgentSession;
import dev.freehand.core.SessionManager;
import dev.freehand.core.SessionMeta;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;

@RestController
@RequestMapping("/api")
public class ApiController {
    private final SessionManager sessions;
    private final ExecutorService executor;

    public ApiController(SessionManager sessions, ExecutorService executor) {
        this.sessions = sessions;
        this.executor = executor;
    }

    @GetMapping("/config")
    public Map<String, Object> config() {
        AgentConfig cfg = sessions.config();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("model", cfg.model());
        out.put("provider", cfg.provider());
        out.put("api_base", cfg.apiBase());
        out.put("api_key_env", cfg.apiKeyEnv());
        out.put("workdir", cfg.workdir().toString());
        out.put("context_window", cfg.contextWindow());
        out.put("has_api_key", cfg.hasApiKey());
        out.put("compaction_enabled", cfg.compaction() != null && cfg.compaction().enabled());
        out.put("bash_timeout_s", cfg.bashTimeoutSeconds());
        out.put("home", cfg.home().toString());
        out.put("title", cfg.webTitle());
        return out;
    }

    @GetMapping("/sessions")
    public List<Map<String, Object>> sessions() {
        return sessions.list();
    }

    @PostMapping("/sessions")
    public Map<String, Object> create(@RequestBody(required = false) Map<String, Object> body) {
        String name = body == null ? null : String.valueOf(body.getOrDefault("name", ""));
        Path workdir = null;
        if (body != null && body.get("workdir") != null && !String.valueOf(body.get("workdir")).isBlank()) {
            workdir = Path.of(String.valueOf(body.get("workdir")));
        }
        AgentSession session = sessions.create(name, workdir);
        return describe(session);
    }

    @GetMapping("/sessions/{id}")
    public Map<String, Object> session(@PathVariable String id) {
        return describe(get(id));
    }

    @GetMapping(value = "/sessions/{id}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(@PathVariable String id) {
        AgentSession session = get(id);
        SseEmitter emitter = session.hub().subscribe();
        session.hub().emit("snapshot", describe(session));
        return emitter;
    }

    @PostMapping("/sessions/{id}/messages")
    public ResponseEntity<Map<String, Object>> message(@PathVariable String id, @RequestBody Map<String, Object> body) {
        AgentSession session = get(id);
        if (session.isRunning()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "this session is already running a turn");
        }
        String text = String.valueOf(body.getOrDefault("text", ""));
        if (text.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "text is required");
        }
        executor.submit(() -> {
            try {
                session.runTurn(text);
            } catch (Exception e) {
                session.hub().emit("error", Map.of("message", String.valueOf(e)));
            }
        });
        return ResponseEntity.accepted().body(Map.of("ok", true, "turn", session.meta().turn + 1));
    }

    @PostMapping("/sessions/{id}/cancel")
    public Map<String, Object> cancel(@PathVariable String id) {
        AgentSession session = get(id);
        session.cancel();
        return Map.of("ok", true);
    }

    @GetMapping(value = "/sessions/{id}/transcript", produces = MediaType.TEXT_PLAIN_VALUE)
    public String transcript(@PathVariable String id) {
        return get(id).transcriptText();
    }

    @PutMapping(value = "/sessions/{id}/transcript", consumes = MediaType.TEXT_PLAIN_VALUE)
    public Map<String, Object> editTranscript(@PathVariable String id, @RequestBody String text) {
        AgentSession session = get(id);
        try {
            session.replaceTranscript(text);
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "invalid transcript: " + e.getMessage());
        }
        return Map.of("ok", true, "items", session.items().size());
    }

    @GetMapping(value = "/sessions/{id}/journal", produces = MediaType.TEXT_PLAIN_VALUE)
    public String journal(@PathVariable String id) throws IOException {
        AgentSession session = get(id);
        Path file = session.home().resolve("journal.jsonl");
        return Files.exists(file) ? Files.readString(file) : "";
    }

    @GetMapping("/sessions/{id}/outputs/{name}")
    public ResponseEntity<String> output(@PathVariable String id, @PathVariable String name) throws IOException {
        AgentSession session = get(id);
        if (!name.matches("[A-Za-z0-9._-]+")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "invalid output name");
        }
        Path file = session.home().resolve("outputs").resolve(name);
        if (!Files.isRegularFile(file)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "no such output");
        }
        String text = Files.readString(file);
        return ResponseEntity.ok().contentType(MediaType.TEXT_PLAIN).body(text);
    }

    private AgentSession get(String id) {
        try {
            return sessions.get(id);
        } catch (SessionManager.SessionNotFound e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage());
        }
    }

    private Map<String, Object> describe(AgentSession session) {
        SessionMeta meta = session.meta();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", session.id());
        out.put("name", meta.name);
        out.put("workdir", meta.workdir);
        out.put("model", meta.model);
        out.put("status", session.isRunning() ? "running" : meta.status);
        out.put("running", session.isRunning());
        out.put("items", session.items());
        out.put("meter", session.meter());
        out.put("turn", meta.turn);
        out.put("context_limit", session.config().contextWindow());
        out.put("transcript_path", session.transcriptFile().toString());
        out.put("cost_usd", meta.costUsd);
        out.put("cost_known", meta.costKnown);
        out.put("summary", meta.finishSummary);
        return out;
    }
}
