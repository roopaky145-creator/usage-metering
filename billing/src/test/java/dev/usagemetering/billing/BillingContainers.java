package dev.usagemetering.billing;

import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.lifecycle.Startable;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * One PostgreSQL and one Kafka for the whole Failsafe JVM, however many Spring test contexts it builds. An IT
 * {@code implements} this interface. Boot's {@code @ServiceConnection} finds these static fields there and registers
 * connection details only; the containers never become beans.
 * <p>That is deliberate. Boot 4.2 closes every container bean when its context closes, including one declared with
 * {@code @Bean(destroyMethod = "")}. Closing the first context would stop the shared Kafka under the second
 * context's producer, which then waits 30 s to close at JVM exit.
 * <p>Each container starts on first use and is never stopped by Spring; Testcontainers' Ryuk removes them at JVM
 * exit. The tags are compose.yaml's. PostgreSQL keeps the image's defaults, so a UTC session proves billing's Hikari
 * init SQL, not the server's setting.
 */
interface BillingContainers {

    @ServiceConnection
    PostgreSQLContainer POSTGRES = started(new PostgreSQLContainer("postgres:18.7"));

    @ServiceConnection
    KafkaContainer KAFKA = started(new KafkaContainer("apache/kafka-native:4.4.0"));

    private static <C extends Startable> C started(C container) {
        container.start();
        return container;
    }
}
