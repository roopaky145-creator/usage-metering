package dev.usagemetering.edge;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;

import io.micrometer.registry.otlp.OtlpMeterRegistry;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.otel.bridge.OtelTracer;
import io.micrometer.tracing.propagation.Propagator;
import io.opentelemetry.sdk.logs.export.LogRecordExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import org.apache.coyote.http11.AbstractHttp11Protocol;
import org.apache.tomcat.util.threads.VirtualThreadExecutor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.tomcat.TomcatWebServer;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Doc 2 A0.4: Spring MVC on virtual threads, actuator probes, and OTLP export off unless the obs profile is on.
 * {@code @AutoConfigureMetrics} and {@code @AutoConfigureTracing} stop Boot's test support from switching export off
 * itself, so application.yaml alone decides what these tests see.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@AutoConfigureMetrics
@AutoConfigureTracing
class EdgeApplicationTest {

    @Autowired
    RestTestClient client;

    @Autowired
    WebServerApplicationContext context;

    @Autowired
    Clock clock;

    @Autowired
    Tracer tracer;

    @Autowired
    Propagator propagator;

    @ParameterizedTest
    @ValueSource(strings = { "/actuator/health/liveness", "/actuator/health/readiness" })
    void health_probes_are_up(String path) {
        client.get().uri(path).exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.status").isEqualTo("UP");
    }

    @Test
    void tomcat_serves_on_virtual_threads_with_doc_1s_keep_alive() {
        var protocol = (AbstractHttp11Protocol<?>) ((TomcatWebServer) context.getWebServer())
                .getTomcat().getConnector().getProtocolHandler();

        assertThat(protocol.getExecutor()).isInstanceOf(VirtualThreadExecutor.class);   // ADR-006
        assertThat(protocol.getKeepAliveTimeout()).isEqualTo(90_000);                    // Doc 1 timeouts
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
        assertThat(context.getBeanNamesForType(SdkTracerProvider.class)).hasSize(1);   // a real SDK, not propagators-only
        Span span = tracer.nextSpan().name("propagation-check").start();
        try {
            Map<String, String> headers = new HashMap<>();
            propagator.inject(span.context(), headers, Map::put);
            // the W3C propagators exist only while management.tracing.export.enabled holds. The flags byte is
            // free-form hex: OTel sets W3C Trace Context Level 2's random-trace-id bit (0x02) beside sampled (0x01)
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
}
