package dev.usagemetering.billing;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.TimeUnit;

import dev.usagemetering.contracts.UsageEvent;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.config.TopicConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import tools.jackson.databind.json.JsonMapper;

/**
 * Doc 2's Slice 0 check "Kafka produce-and-consume round trip": the base golden samples travel through a
 * usage-events topic shaped like Doc 1's (6 partitions, 7 days, keyed by customer ID) on apache/kafka-native 4.4, and
 * come back as equal records through billing's JsonMapper. Boot's own KafkaTemplate and ConsumerFactory, wired by
 * {@code @ServiceConnection}. Same annotations as {@link BillingApplicationIT}, so Spring reuses its context.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@AutoConfigureMetrics
@AutoConfigureTracing
class KafkaRoundTripIT implements BillingContainers {

    private static final String TOPIC = "usage-events";
    private static final List<String> SAMPLES = List.of("ai-call.json", "meter-usage.json");

    @Autowired
    KafkaAdmin admin;

    @Autowired
    KafkaTemplate<String, String> template;

    @Autowired
    ConsumerFactory<String, String> consumerFactory;

    @Autowired
    JsonMapper mapper;

    @Test
    void golden_samples_round_trip_through_usage_events() throws Exception {
        admin.createOrModifyTopics(TopicBuilder.name(TOPIC).partitions(6).replicas(1)
                .config(TopicConfig.RETENTION_MS_CONFIG, "604800000").build());   // compose.yaml's topic-init, Doc 1

        List<UsageEvent> sent = new ArrayList<>();
        for (String sample : SAMPLES) {
            String json = read(sample);
            UsageEvent event = mapper.readValue(json, UsageEvent.class);
            template.send(TOPIC, event.customerId().toString(), json).get(10, TimeUnit.SECONDS);   // acknowledged
            sent.add(event);
        }

        Properties overrides = new Properties();
        overrides.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false");   // no group: assigned partitions, no commits
        try (Consumer<String, String> consumer = consumerFactory.createConsumer(null, null, null, overrides)) {
            var partitions = consumer.partitionsFor(TOPIC);
            assertThat(partitions).hasSize(6);
            List<TopicPartition> assigned = partitions.stream()
                    .map((info) -> new TopicPartition(TOPIC, info.partition())).toList();
            consumer.assign(assigned);
            consumer.seekToBeginning(assigned);   // offset 0 on every partition, whatever auto.offset.reset says

            List<ConsumerRecord<String, String>> received = new ArrayList<>();
            KafkaTestUtils.getRecords(consumer, Duration.ofSeconds(30), SAMPLES.size()).forEach(received::add);

            // both samples share one customer, so one partition holds them in send order
            assertThat(received).hasSize(SAMPLES.size());
            for (int i = 0; i < SAMPLES.size(); i++) {
                ConsumerRecord<String, String> record = received.get(i);
                assertThat(record.key()).isEqualTo(sent.get(i).customerId().toString());
                assertThat(mapper.readValue(record.value(), UsageEvent.class)).isEqualTo(sent.get(i));
            }
            assertThat(received).extracting(ConsumerRecord::partition).containsOnly(received.get(0).partition());
        }
    }

    private static String read(String sample) throws IOException {
        try (InputStream in = new ClassPathResource("dev/usagemetering/contracts/golden/v1/" + sample).getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
