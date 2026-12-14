package dev.freehand.core;

/** An API error with enough detail for the loop to decide whether to compact, strip, retry or stop. */
public class ModelException extends Exception {
    private final int status;
    private final String body;
    private final String code;

    public ModelException(int status, String body, String code) {
        super("HTTP " + status + ": " + abbreviate(body));
        this.status = status;
        this.body = body == null ? "" : body;
        this.code = code == null ? "" : code;
    }

    public ModelException(int status, String body) {
        this(status, body, "");
    }

    public int status() {
        return status;
    }

    public String body() {
        return body;
    }

    public String code() {
        return code;
    }

    public boolean contextOverflow() {
        String lower = body.toLowerCase();
        return code.equals("context_length_exceeded")
                || lower.contains("context length")
                || lower.contains("context window")
                || lower.contains("maximum context")
                || lower.contains("prompt is too long")
                || lower.contains("input token count")
                || lower.contains("exceeded the model's context size");
    }

    private static String abbreviate(String body) {
        if (body == null) {
            return "";
        }
        return body.length() <= 500 ? body : body.substring(0, 500) + "…";
    }
}
