package dev.freehand.core;

/** Thrown when the person stops a turn; it must unwind without being turned into a model-visible tool error. */
public class CancelledException extends RuntimeException {
    public CancelledException() {
        super("cancelled");
    }
}
