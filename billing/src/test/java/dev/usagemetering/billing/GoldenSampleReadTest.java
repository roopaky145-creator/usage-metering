package dev.usagemetering.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import dev.usagemetering.contracts.UsageEvent;
import dev.usagemetering.contracts.UsageLine;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.json.JsonTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import tools.jackson.databind.DatabindException;
import tools.jackson.databind.exc.ValueInstantiationException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Doc 1 "Both apps' tests read every golden sample" and the Slice 0 check "the extra-field sample parses", through
 * Boot's own {@link JsonMapper} as application.yaml configures it (CLAUDE.md: JSON tests use the app's mapper).
 * billing only reads events; the write half of each round trip proves the global non_null rule billing's REST
 * responses share.
 */
@JsonTest
class GoldenSampleReadTest {

    private static final String GOLDEN = "classpath*:dev/usagemetering/contracts/golden/v1/*.json";
    private static final String SCHEMA = "dev/usagemetering/contracts/usage-event-v1.schema.json";
    private static final String EXTRA_FIELDS = "-extra-fields.json";
    private static final UUID CUSTOMER = UUID.fromString("0193d6a0-11aa-7bbb-8ccc-2233445566ff");

    @Autowired
    JsonMapper mapper;

    static List<Resource> samples() {
        try {
            List<Resource> found = Arrays.asList(new PathMatchingResourcePatternResolver().getResources(GOLDEN));
            // a moved or renamed folder must fail here, not test nothing
            assertThat(found).extracting(Resource::getFilename)
                    .contains("ai-call.json", "meter-usage.json", "ai-call-extra-fields.json");
            return found;
        }
        catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    static Stream<Resource> baseSamples() {
        return samples().stream().filter((sample) -> !sample.getFilename().endsWith(EXTRA_FIELDS));
    }

    static Stream<Resource> extraFieldSamples() {
        return samples().stream().filter((sample) -> sample.getFilename().endsWith(EXTRA_FIELDS));
    }

    @ParameterizedTest
    @MethodSource("baseSamples")
    void sample_round_trips_to_the_same_json(Resource sample) {
        JsonNode original = tree(sample);
        UsageEvent event = event(sample);
        String written = mapper.writeValueAsString(event);
        JsonNode rewritten = mapper.readTree(written);

        assertThat(rewritten).isEqualTo(original);   // absent fields stay absent (non_null)
        JsonNode eventTime = rewritten.get("eventTime");
        assertThat(eventTime.isString()).isTrue();   // Doc 1: RFC 3339 strings, never epoch numbers
        assertThat(eventTime.stringValue()).matches(schemaEventTimePattern());
        assertThat(Instant.parse(eventTime.stringValue())).isEqualTo(event.eventTime());
        assertThat(mapper.readValue(written, UsageEvent.class)).isEqualTo(event);
    }

    @ParameterizedTest
    @MethodSource("extraFieldSamples")
    void extra_fields_sample_parses_like_its_base_sample(Resource sample) {
        Resource base = new ClassPathResource("dev/usagemetering/contracts/golden/v1/"
                + sample.getFilename().replace(EXTRA_FIELDS, ".json"));

        UsageEvent event = event(sample);   // Doc 1: consumers ignore unknown fields, top-level and per line

        assertThat(event).isEqualTo(event(base));
        assertThat(mapper.readTree(mapper.writeValueAsString(event))).isEqualTo(tree(base));
    }

    @Test
    void ai_call_sample_maps_to_doc_1s_envelope() {
        UsageEvent expected = new UsageEvent(1, UUID.fromString("0193d6a2-5c4e-7b21-9f3a-1c2d3e4f5a6b"),
                UsageEvent.AI_CALL, CUSTOMER, Instant.parse("2027-01-15T10:22:31.123Z"), "edge",
                List.of(new UsageLine("nova-micro.input_tokens", 1840L, 64400L),
                        new UsageLine("nova-micro.output_tokens", 412L, 57680L)),
                3, 1);

        assertThat(event(golden("ai-call.json"))).isEqualTo(expected);
    }

    @Test
    void meter_usage_sample_carries_no_price_version_attempt_or_cost() {
        UsageEvent expected = new UsageEvent(1, UUID.fromString("9c4b7e1a-2f63-0d85-a1e7-3b6c5d9f8e20"),
                UsageEvent.METER_USAGE, CUSTOMER, Instant.parse("2027-01-15T10:00:00Z"), "edge",
                List.of(new UsageLine("storage.gb_hours", 12L, null)), null, null);

        assertThat(event(golden("meter-usage.json"))).isEqualTo(expected);
    }

    @Test
    void fractional_quantity_fails_instead_of_truncating() {
        JsonNode sample = tree(golden("meter-usage.json"));
        ((ObjectNode) sample.get("lines").get(0)).put("quantity", 12.7);
        String json = mapper.writeValueAsString(sample);

        assertThatExceptionOfType(DatabindException.class)   // accept-float-as-int: false (A0.8 handoff)
                .isThrownBy(() -> mapper.readValue(json, UsageEvent.class))
                .withMessageContaining("12.7");
    }

    @Test
    void failed_record_check_surfaces_as_value_instantiation() {
        JsonNode sample = tree(golden("meter-usage.json"));
        ((ObjectNode) sample).put("priceVersion", 3);   // meter.usage carries no priceVersion (UsageEvent's check)
        String json = mapper.writeValueAsString(sample);

        // the exception B1.3's consumer classes as unparseable and dead-letters (A0.8 handoff)
        assertThatExceptionOfType(ValueInstantiationException.class)
                .isThrownBy(() -> mapper.readValue(json, UsageEvent.class))
                .withMessageContaining("meter.usage carries no priceVersion or attemptNo");
    }

    private static Resource golden(String name) {
        return new ClassPathResource("dev/usagemetering/contracts/golden/v1/" + name);
    }

    private JsonNode tree(Resource resource) {
        try (InputStream in = resource.getInputStream()) {
            return mapper.readTree(in);
        }
        catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private UsageEvent event(Resource resource) {
        try (InputStream in = resource.getInputStream()) {
            return mapper.readValue(in, UsageEvent.class);
        }
        catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    /** The v1 schema's own eventTime pattern, so this test and the schema cannot drift apart. */
    private String schemaEventTimePattern() {
        return tree(new ClassPathResource(SCHEMA)).at("/properties/eventTime/pattern").stringValue();
    }
}
