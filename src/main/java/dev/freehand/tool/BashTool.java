package dev.freehand.tool;

import dev.freehand.core.CancelledException;
import dev.freehand.core.Json;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * The only tool: bash -lc. The model chooses the timeout (1..86400s), may start detached jobs, and gets stdout+stderr
 * merged, the exit code and the duration. Large output is written to a file and the middle is elided.
 */
public final class BashTool {
    private static final int OUTPUT_HEAD = 2_000_000;
    private static final int OUTPUT_TAIL = 2_000_000;
    private static final int OUTPUT_LIMIT = 4_000_000;

    public record Result(String output, int exitCode, boolean killed, double seconds, Path file, String error) {
        public boolean failed() {
            return error != null;
        }

        public String modelText(int maxChars) {
            if (error != null) {
                return error;
            }
            String shown = truncateMiddle(output, maxChars, file);
            String tail = killed ? "[killed after timeout]" : String.format(java.util.Locale.ROOT, "[exit %d, %.1fs]",
                    exitCode, seconds);
            return (shown.strip().isEmpty() ? "" : shown.stripTrailing() + "\n") + tail;
        }
    }

    public static Map<String, Object> spec(String user) {
        Map<String, Object> description = new LinkedHashMap<>();
        description.put("type", "string");
        description.put("description", "Required: a clear, concise description of what this command does, in active voice "
                + "and in the person's language. Never use words like 'complex' or 'risk'; just describe what it does. "
                + "Use plain words, not internal reasoning. Do not echo the command's text, flags or file paths: the "
                + "person often reads this description without seeing the command. For simple commands (git, npm, "
                + "standard CLI tools), keep it brief (about 5–10 English words): ls → 'List files in current directory'; "
                + "git status → 'Show working tree status'. For commands harder to parse at a glance, add context: "
                + "find . -name '*.tmp' -delete → 'Find and delete temporary files recursively'.");

        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("command", Map.of("type", "string"));
        properties.put("timeout_s", Map.of("type", "integer", "description", "seconds before the command is killed"));
        properties.put("description", description);

        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("type", "object");
        parameters.put("properties", properties);
        parameters.put("required", List.of("command", "description"));
        parameters.put("additionalProperties", false);

        Map<String, Object> tool = new LinkedHashMap<>();
        tool.put("type", "function");
        tool.put("name", "bash");
        tool.put("description", "Run a bash command (bash -lc) as " + user + " in the workdir from config.json. "
                + "Returns combined stdout+stderr and the exit code; the process group is killed after timeout_s seconds "
                + "(default from config.json). For a job that should keep running, start it detached and log to a file: "
                + "nohup CMD > LOG 2>&1 &  then read LOG later.");
        tool.put("parameters", parameters);
        return tool;
    }

    public Result run(String command, int timeoutSeconds, Path workdir, Path outFile, Path sessionHome,
                      Consumer<Process> onStart) throws IOException, InterruptedException {
        long started = System.nanoTime();
        Files.createDirectories(workdir);
        Files.createDirectories(outFile.getParent());
        Files.writeString(outFile, "$ " + command + "\n", StandardCharsets.UTF_8);

        List<String> argv = List.of(shell(), "-lc", command);
        ProcessBuilder pb = new ProcessBuilder(argv)
                .directory(workdir.toFile())
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.appendTo(outFile.toFile()))
                .redirectInput(ProcessBuilder.Redirect.from(Path.of("/dev/null").toFile()));
        pb.environment().put("FREEHAND_SESSION", sessionHome.toString());
        pb.environment().remove("FREEHAND_API_KEY");
        Process process = pb.start();
        if (onStart != null) {
            onStart.accept(process);
        }
        boolean killed = false;
        int exit;
        try {
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                killed = true;
                killTree(process);
                process.waitFor(5, TimeUnit.SECONDS);
            }
            exit = process.exitValue();
        } finally {
            if (process.isAlive()) {
                killTree(process);
            }
            if (onStart != null) {
                onStart.accept(null);
            }
        }
        double seconds = (System.nanoTime() - started) / 1_000_000_000.0;
        String text = readOutput(outFile);
        String prefix = "$ " + command + "\n";
        if (text.startsWith(prefix)) {
            text = text.substring(prefix.length());
        }
        return new Result(text, exit, killed, seconds, outFile, null);
    }

    private static String shell() {
        Path bash = Path.of("/bin/bash");
        return Files.isExecutable(bash) ? bash.toString() : "sh";
    }

    private static void killTree(Process process) {
        // Kill children first: a shell that dies leaves detached grandchildren otherwise.
        List<ProcessHandle> descendants = new ArrayList<>(process.descendants().toList());
        for (ProcessHandle handle : descendants) {
            handle.destroy();
        }
        process.destroy();
        try {
            if (!process.waitFor(500, TimeUnit.MILLISECONDS)) {
                for (ProcessHandle handle : descendants) {
                    handle.destroyForcibly();
                }
                process.destroyForcibly();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public static String readOutput(Path file) throws IOException {
        long size = Files.size(file);
        if (size <= OUTPUT_LIMIT) {
            return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        }
        byte[] head = new byte[OUTPUT_HEAD];
        byte[] tail = new byte[OUTPUT_TAIL];
        try (InputStream in = Files.newInputStream(file, StandardOpenOption.READ)) {
            int read = in.readNBytes(head, 0, OUTPUT_HEAD);
            if (read < OUTPUT_HEAD) {
                return new String(head, 0, read, StandardCharsets.UTF_8);
            }
            in.skip(size - OUTPUT_HEAD - OUTPUT_TAIL);
            int tailRead = in.readNBytes(tail, 0, OUTPUT_TAIL);
            String marker = "\n…[" + (size - OUTPUT_HEAD - OUTPUT_TAIL) + " bytes omitted here; full output: " + file + "]…\n";
            return new String(head, StandardCharsets.UTF_8) + marker + new String(tail, 0, tailRead, StandardCharsets.UTF_8);
        }
    }

    /** Keep the head and the tail, where errors usually are, and name the full-output file in the elision marker. */
    public static String truncateMiddle(String text, int limit, Path file) {
        if (text == null) {
            return "";
        }
        if (limit <= 0 || text.length() <= limit) {
            return text;
        }
        int head = Math.max(1, limit * 3 / 5);
        int tail = Math.max(1, limit - head);
        int omitted = text.length() - head - tail;
        return text.substring(0, head)
                + "\n…[" + omitted + " chars omitted; full output: " + file + "]…\n"
                + text.substring(text.length() - tail);
    }

    public static String validate(Map<String, Object> args) {
        Object description = args.get("description");
        if (description == null || String.valueOf(description).isBlank()) {
            return "bash: description is required: say what the command does, in active voice and in the person's language";
        }
        Object command = args.get("command");
        if (command == null || String.valueOf(command).isBlank()) {
            return "bash: command is required";
        }
        Object raw = args.get("timeout_s");
        if (raw != null) {
            try {
                double value = Double.parseDouble(String.valueOf(raw));
                int timeout = (int) value;
                if (timeout < 1 || timeout > 86400) {
                    return "bash: timeout_s must be between 1 and 86400 seconds, got " + timeout
                            + "; the command was not run";
                }
            } catch (NumberFormatException e) {
                return "bash: timeout_s must be a number of seconds, got " + Json.write(raw)
                        + "; the command was not run";
            }
        }
        return null;
    }

    public static int timeout(Map<String, Object> args, int fallback) {
        Object raw = args.get("timeout_s");
        if (raw == null) {
            return fallback;
        }
        return (int) Double.parseDouble(String.valueOf(raw));
    }

    public static CancelledException cancelled() {
        return new CancelledException();
    }
}
