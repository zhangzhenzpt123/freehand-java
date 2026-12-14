package dev.freehand;

import dev.freehand.tool.BashTool;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class BashToolTest {
    @TempDir
    Path temp;

    @Test
    void returnsCombinedOutputAndExitCode() throws Exception {
        BashTool.Result result = new BashTool().run("echo out; echo err >&2; exit 3", 10,
                temp, temp.resolve("out.txt"), temp, p -> {
                });
        String text = result.modelText(40_000);
        assertThat(text).contains("out").contains("err").contains("[exit 3");
        assertThat(result.exitCode()).isEqualTo(3);
        assertThat(result.killed()).isFalse();
    }

    @Test
    void killsACommandAtTheModelChosenTimeout() throws Exception {
        long start = System.nanoTime();
        BashTool.Result result = new BashTool().run("sleep 30", 1, temp, temp.resolve("out.txt"), temp, p -> {
        });
        double elapsed = (System.nanoTime() - start) / 1e9;
        assertThat(result.killed()).isTrue();
        assertThat(elapsed).isLessThan(8.0);
        assertThat(result.modelText(40_000)).contains("[killed after timeout]");
    }

    @Test
    void truncatesTheMiddleAndNamesTheFullOutputFile() throws Exception {
        Path file = temp.resolve("big.txt");
        Files.writeString(file, "A".repeat(10_000) + "TAIL");
        String truncated = BashTool.truncateMiddle(Files.readString(file), 200, file);
        assertThat(truncated.length()).isLessThan(400);
        assertThat(truncated).contains("TAIL").contains("chars omitted").contains(file.toString());
    }

    @Test
    void validatesTheModelFacingArguments() {
        assertThat(BashTool.validate(Map.of("command", "ls"))).contains("description is required");
        assertThat(BashTool.validate(Map.of("command", "ls", "description", "List files"))).isNull();
        assertThat(BashTool.validate(Map.of("command", "ls", "description", "List", "timeout_s", 0)))
                .contains("between 1 and 86400");
        assertThat(BashTool.timeout(Map.of("timeout_s", 42.0), 120)).isEqualTo(42);
    }
}
