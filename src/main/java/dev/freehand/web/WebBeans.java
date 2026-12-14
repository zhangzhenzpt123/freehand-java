package dev.freehand.web;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Configuration
public class WebBeans {
    /** One virtual thread per turn: blocking model and bash I/O costs a platform thread nothing. */
    @Bean(destroyMethod = "close")
    public ExecutorService turnExecutor() {
        return Executors.newVirtualThreadPerTaskExecutor();
    }
}
