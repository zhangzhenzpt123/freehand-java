package dev.freehand;

import dev.freehand.core.Meter;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MeterTest {
    @Test
    void rendersTheLineTheModelSeesAfterEveryTurn() {
        Meter meter = new Meter(3, 12_345, 200_000, 45_678, 12_000, 1_234, 0.42, true, 72.0);
        assertThat(meter.line()).isEqualTo(
                "[harness] turn 3 | context 12,345 / 200,000 tokens | total in 45,678 (cached 12,000) out 1,234"
                        + " | $0.42 | 1.2 min elapsed");
        assertThat(meter.contextFraction()).isBetween(0.06, 0.07);
    }

    @Test
    void saysCostUnknownRatherThanInventingZero() {
        Meter meter = new Meter(1, 100, null, 100, 0, 10, 0, false, 1.0);
        assertThat(meter.line()).doesNotContain("$").contains("turn 1").contains("context 100 tokens");
    }
}
