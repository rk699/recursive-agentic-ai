package com.example.recursiveagent;

import com.example.recursiveagent.config.AgentProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties(AgentProperties.class)
public class RecursiveAgentApplication {

    /**
     * Bootstraps the Spring Boot application context and starts the embedded Tomcat server.
     * Used as the single JVM entry point that wires auto-configuration, JPA, Spring AI Ollama, and REST endpoints.
     */
    public static void main(String[] args) {
        SpringApplication.run(RecursiveAgentApplication.class, args);
    }
}
