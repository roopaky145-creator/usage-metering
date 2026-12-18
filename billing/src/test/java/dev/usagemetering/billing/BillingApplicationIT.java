package dev.usagemetering.billing;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.TimeZone;

import javax.sql.DataSource;

import com.zaxxer.hikari.HikariDataSource;
import io.micrometer.registry.otlp.OtlpMeterRegistry;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.otel.bridge.OtelTracer;
import io.micrometer.tracing.propagation.Propagator;
import io.opentelemetry.sdk.logs.export.LogRecordExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.Location;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Doc 2 A0.9 with no profile set, which means Doc 1's laptop mode (consumer and api in one JVM): Flyway on PostgreSQL
 * 18, Hibernate validate, a UTC session whatever the JVM's zone, actuator probes, and OTLP export off unless obs is on.
 * {@code @AutoConfigureMetrics} and {@code @AutoConfigureTracing} stop Boot's test support from switching export off
 * itself, so application.yaml alone decides. {@link KafkaRoundTripIT} carries the same annotations and shares this
 * context.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@AutoConfigureMetrics
@AutoConfigureTracing
class BillingApplicationIT implements BillingContainers {

    @Autowired
    RestTestClient client;

    @Autowired
    ApplicationContext context;

    @Autowired
    Environment environment;

    @Autowired
    ObjectProvider<Flyway> flyway;   // optional, so a context without Flyway fails one test, not all of them

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DataSource dataSource;

    @Autowired
    Clock clock;

    @Autowired
    Tracer tracer;

    @Autowired
    Propagator propagator;

    @Test
    void no_profile_set_means_both_roles() {
        assertThat(environment.getActiveProfiles()).isEmpty();
        assertThat(environment.getDefaultProfiles()).containsExactly("consumer", "api");   // ADR-005 laptop mode
    }

    @ParameterizedTest
    @ValueSource(strings = { "/actuator/health/liveness", "/actuator/health/readiness" })
    void health_probes_are_up(String path) {
        client.get().uri(path).exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.status").isEqualTo("UP");
    }

    @Test
    void flyway_baseline_on_postgresql_18() {
        Flyway migrator = flyway.getIfAvailable();
        assertThat(migrator).as("Flyway runs under api (Doc 2 B4.2)").isNotNull();
        assertThat(Arrays.stream(migrator.getConfiguration().getLocations()).map(Location::getDescriptor))
                .containsExactly("classpath:db/migration");
        // no migration until B1.1 lands V1__core.sql; info() needs no flyway_schema_history table
        assertThat(migrator.info().applied()).isEmpty();
        assertThat(migrator.info().pending()).isEmpty();
        assertThat(jdbc.sql("SHOW server_version_num").query(Integer.class).single()).isBetween(180000, 189999);
    }

    @Test
    void hibernate_only_validates() {
        assertThat(jpaProperties().get("hibernate.hbm2ddl.auto")).isEqualTo("validate");   // application-api.yaml
    }

    @Test
    void session_is_utc_even_when_the_jvm_is_not() throws SQLException {
        var pool = dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean();
        TimeZone original = TimeZone.getDefault();
        try {
            // PgJDBC sends the JVM's zone when it connects; only the Hikari init SQL brings the session back to UTC
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"));
            pool.softEvictConnections();
            try (Connection connection = dataSource.getConnection();
                    Statement statement = connection.createStatement();
                    ResultSet result = statement.executeQuery("SHOW TimeZone")) {
                result.next();
                assertThat(result.getString(1)).isEqualTo("UTC");
            }
        }
        finally {
            TimeZone.setDefault(original);
            pool.softEvictConnections();
        }
    }

    @Test
    void nothing_exports_over_otlp_without_the_obs_profile() {
        assertThat(context.getBeanNamesForType(OtlpMeterRegistry.class)).isEmpty();   // the one with a default URL
        assertThat(context.getBeanNamesForType(SpanExporter.class)).isEmpty();        // any transport, HTTP or gRPC
        assertThat(context.getBeanNamesForType(LogRecordExporter.class)).isEmpty();
    }

    @Test
    void tracing_and_w3c_propagation_stay_on_while_nothing_exports() {
        assertThat(tracer).isInstanceOf(OtelTracer.class);                             // not Tracer.NOOP
        assertThat(context.getBeanNamesForType(SdkTracerProvider.class)).hasSize(1);
        Span span = tracer.nextSpan().name("propagation-check").start();
        try {
            Map<String, String> headers = new HashMap<>();
            propagator.inject(span.context(), headers, Map::put);
            assertThat(headers.get("traceparent"))
                    .matches("00-" + span.context().traceId() + "-" + span.context().spanId() + "-[0-9a-f]{2}");
        }
        finally {
            span.end();
        }
    }

    @Test
    void the_clock_is_utc() {
        assertThat(clock.getZone()).isEqualTo(ZoneOffset.UTC);
    }

    private Map<String, Object> jpaProperties() {
        return context.getBean("&entityManagerFactory", LocalContainerEntityManagerFactoryBean.class).getJpaPropertyMap();
    }
}
