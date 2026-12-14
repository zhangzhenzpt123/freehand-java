package dev.freehand;

import dev.freehand.cli.HeadlessRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;

@SpringBootApplication
public class FreehandApplication {
    public static void main(String[] args) {
        boolean headless = false;
        for (String arg : args) {
            if (arg.equals("--task") || arg.startsWith("--task=")) {
                headless = true;
                break;
            }
        }
        if (headless) {
            System.setProperty("spring.main.web-application-type", "none");
        }
        ConfigurableApplicationContext context = SpringApplication.run(FreehandApplication.class, args);
        if (headless) {
            int code = HeadlessRunner.exitCode;
            System.exit(SpringApplication.exit(context, () -> code));
        }
    }
}
