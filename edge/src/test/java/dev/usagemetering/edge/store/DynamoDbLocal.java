package dev.usagemetering.edge.store;

import java.net.URI;
import java.time.Duration;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.awscore.retry.AwsRetryStrategy;
import software.amazon.awssdk.http.apache5.Apache5HttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;

/**
 * One DynamoDB Local for the whole test JVM, and the two clients that talk to it.
 * <p>The image tag and container port are compose.yaml's ({@code DynamoDbLocalImageTest} checks both). Two things
 * differ from compose, on purpose: {@code -inMemory} instead of compose's {@code -dbPath} volume, so nothing outlives
 * the JVM; and a random host port from Testcontainers instead of 8000, so a running Compose stack doesn't clash.
 * <p>The container starts on first use, in {@link Holder}, so reading the constants starts nothing. It is never
 * stopped: Testcontainers' Ryuk removes it when the JVM exits.
 */
final class DynamoDbLocal {

    static final String IMAGE = "amazon/dynamodb-local:3.3.2";
    static final int PORT = 8000;

    private DynamoDbLocal() {
    }

    /** Doc 1's timeouts table: 300 ms attempt, 1 s call, 3 attempts. For the item reads and writes under test. */
    static DynamoDbClient dataClient() {
        return Holder.DATA;
    }

    /**
     * Table administration only (create, describe, TTL). Not Doc 1's data path, so its timeouts are generous: a cold
     * DynamoDB Local on a CI runner can take longer than 300 ms to create a table.
     */
    static DynamoDbClient adminClient() {
        return Holder.ADMIN;
    }

    private static final class Holder {

        private static final GenericContainer<?> CONTAINER = started(new GenericContainer<>(DockerImageName.parse(IMAGE))
                .withCommand("-jar", "DynamoDBLocal.jar", "-inMemory", "-sharedDb")
                .withEnv("JAVA_TOOL_OPTIONS", "-Xms64m -Xmx256m")
                .withExposedPorts(PORT));

        private static final DynamoDbClient DATA = client(Duration.ofMillis(300), Duration.ofSeconds(1));
        private static final DynamoDbClient ADMIN = client(Duration.ofSeconds(10), Duration.ofSeconds(30));

        private static GenericContainer<?> started(GenericContainer<?> container) {
            container.start();
            return container;
        }

        private static DynamoDbClient client(Duration attemptTimeout, Duration callTimeout) {
            return DynamoDbClient.builder()
                    .endpointOverride(URI.create("http://" + CONTAINER.getHost() + ":" + CONTAINER.getMappedPort(PORT)))
                    .region(Region.US_EAST_1)
                    // DynamoDB Local checks no signature; -sharedDb ignores the key and Region.
                    .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("local", "local")))
                    .httpClientBuilder(Apache5HttpClient.builder())
                    .overrideConfiguration(c -> c
                            .apiCallAttemptTimeout(attemptTimeout)
                            .apiCallTimeout(callTimeout)
                            .retryStrategy(AwsRetryStrategy.standardRetryStrategy().toBuilder().maxAttempts(3).build()))
                    .build();
        }
    }
}
