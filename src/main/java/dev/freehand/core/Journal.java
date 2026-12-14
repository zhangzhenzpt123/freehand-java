package dev.freehand.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/** Append-only journal.jsonl, outside the model's context; it is the audit trail the UI and tests can read. */
public final class Journal {
    private final Path file;

    public Journal(Path file) {
        this.file = file;
    }

    public synchronized void write(String kind, Map<String, ?> fields) {
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("ts", Instant.now().toEpochMilli() / 1000.0);
        record.put("kind", kind);
        if (fields != null) {
            record.putAll(fields);
        }
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, Json.writeCompact(record) + "\n", StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            // Journaling must never take the agent down.
            System.err.println("journal write failed: " + e.getMessage());
        }
    }
}
