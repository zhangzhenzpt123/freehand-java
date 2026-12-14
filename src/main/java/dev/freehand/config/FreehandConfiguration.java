package dev.freehand.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class FreehandConfiguration {
    @Bean
    public AgentConfig agentConfig() {
        return AgentConfigLoader.load();
    }
}
