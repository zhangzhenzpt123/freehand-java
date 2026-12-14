package dev.freehand.cli;

import dev.freehand.core.AgentSession;
import dev.freehand.core.SessionManager;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.List;

/**
 * freehand-java --task="fix the failing test" [--session=ID] [--workdir=PATH]
 * Activity stays on stderr; the final summary goes to stdout, like `freehand -p`.
 */
@Component
public class HeadlessRunner implements ApplicationRunner {
    public static volatile int exitCode = 0;

    private final SessionManager sessions;

    public HeadlessRunner(SessionManager sessions) {
        this.sessions = sessions;
    }

    @Override
    public void run(ApplicationArguments args) {
        List<String> tasks = args.getOptionValues("task");
        if (tasks == null || tasks.isEmpty()) {
            return;
        }
        String task = String.join(" ", tasks);
        AgentSession session;
        List<String> resume = args.getOptionValues("session");
        if (resume != null && !resume.isEmpty()) {
            session = sessions.get(resume.get(0));
        } else {
            List<String> workdir = args.getOptionValues("workdir");
            session = sessions.create("headless", workdir == null || workdir.isEmpty() ? null : Path.of(workdir.get(0)));
        }
        session.runTurn(task);
        System.err.println(session.meter().line());
        String summary = session.meta().finishSummary == null ? "" : session.meta().finishSummary;
        System.out.println(summary);
        boolean ok = "done".equals(session.meta().status);
        exitCode = ok ? 0 : 1;
    }
}
