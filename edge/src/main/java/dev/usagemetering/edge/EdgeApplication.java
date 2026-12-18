package dev.usagemetering.edge;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.TimeZone;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

/**
 * edge: the AI gateway and {@code /v1/usage}. It owns DynamoDB and reaches billing only through Kafka (ADR-005).
 * Shared beans that aren't clients sit here; subpackages inject them and never import this class (CLAUDE.md).
 */
@SpringBootApplication
public class EdgeApplication {

    public static void main(String[] args) {
        TimeZone.setDefault(TimeZone.getTimeZone(ZoneOffset.UTC)); // CLAUDE.md "Pin UTC", before anything reads it
        SpringApplication.run(EdgeApplication.class, args);
    }

    /** edge's only source of "now" (CLAUDE.md, Time); tests use a fixed clock. */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
