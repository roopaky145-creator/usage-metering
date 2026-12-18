package dev.usagemetering.billing;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.TimeZone;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

/**
 * billing: one codebase, two Spring profiles (ADR-005). consumer turns usage-events into hourly totals with
 * JdbcClient; api serves the catalog, invoices and period close with JPA. Both run in one JVM on a laptop, the
 * default when no profile is set, and as separate ECS services on AWS. billing owns PostgreSQL and reaches edge only
 * through Kafka. Shared beans that aren't clients sit here; subpackages inject them and never import this class
 * (CLAUDE.md).
 */
@SpringBootApplication
public class BillingApplication {

    public static void main(String[] args) {
        TimeZone.setDefault(TimeZone.getTimeZone(ZoneOffset.UTC)); // CLAUDE.md "Pin UTC", before anything reads it
        SpringApplication.run(BillingApplication.class, args);
    }

    /** billing's only source of "now" (CLAUDE.md, Time); tests use a fixed clock. */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
