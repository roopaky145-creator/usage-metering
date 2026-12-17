package dev.usagemetering.contracts;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * One record on the {@code usage-events} topic: version 1 of the envelope in Doc 1
 * (Step 3, Kafka). Its JSON Schema and golden samples are resources under
 * {@code dev/usagemetering/contracts/}.
 *
 * <p>Component names are the JSON field names, so each app's {@code JsonMapper} maps this record
 * without annotations. Add no {@code getX()} or {@code isX()} methods: Jackson would write them as
 * extra fields.
 *
 * <p>Compatibility (Doc 1): consumers ignore unknown fields, so version 1 grows only by optional
 * fields. A breaking change ships as {@code schemaVersion} 2, which the consumer learns to read
 * before any producer sends it. The checks below run when edge builds an event and when billing
 * parses one; billing dead-letters an event it can't parse.
 *
 * @param schemaVersion always {@value #SCHEMA_VERSION}
 * @param eventId       the dedup key: an AI call's {@code rid}, or a {@code /v1/usage} event's
 *                      hashed ID (ADR-009)
 * @param type          {@value #AI_CALL} or {@value #METER_USAGE}: a {@code String}, because an enum
 *                      constant can't take a dotted name without an annotation
 * @param customerId    the customer, also the Kafka record key
 * @param eventTime     an AI call's claim time, or a {@code /v1/usage} event's own time; it picks
 *                      the billing month and the dedup partition
 * @param source        the app that produced the event: {@code edge}
 * @param lines         one or more quantities, each meter at most once
 * @param priceVersion  {@value #AI_CALL} only: the version of the model price edge costed the call at,
 *                      counting from 1
 * @param attemptNo     {@value #AI_CALL} only: the attempt that completed, counting from 1
 */
public record UsageEvent(
        int schemaVersion,
        UUID eventId,
        String type,
        UUID customerId,
        Instant eventTime,
        String source,
        List<UsageLine> lines,
        Integer priceVersion,
        Integer attemptNo) {

    public static final int SCHEMA_VERSION = 1;
    public static final String AI_CALL = "ai.call";
    public static final String METER_USAGE = "meter.usage";

    public UsageEvent {
        if (schemaVersion != SCHEMA_VERSION) {
            throw new IllegalArgumentException("schemaVersion must be " + SCHEMA_VERSION + ": " + schemaVersion);
        }
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(customerId, "customerId");
        Objects.requireNonNull(eventTime, "eventTime");
        Objects.requireNonNull(source, "source");
        if (source.isBlank()) {
            throw new IllegalArgumentException("source must not be blank");
        }
        lines = List.copyOf(Objects.requireNonNull(lines, "lines")); // immutable; throws on a null line
        if (lines.isEmpty()) {
            throw new IllegalArgumentException("lines must not be empty");
        }
        var meters = new HashSet<String>();
        for (var line : lines) {
            if (!meters.add(line.meter())) { // Doc 1's usage_adjustment is UNIQUE (event_id, meter)
                throw new IllegalArgumentException("meter appears twice: " + line.meter());
            }
        }
        switch (type) {
            case AI_CALL -> {
                Objects.requireNonNull(priceVersion, "priceVersion is required on ai.call");
                Objects.requireNonNull(attemptNo, "attemptNo is required on ai.call");
                if (priceVersion < 1) {
                    throw new IllegalArgumentException("priceVersion must be at least 1: " + priceVersion);
                }
                if (attemptNo < 1) {
                    throw new IllegalArgumentException("attemptNo must be at least 1: " + attemptNo);
                }
                for (var line : lines) {
                    if (line.costNanos() == null) {
                        throw new IllegalArgumentException("costNanos is required on ai.call line " + line.meter());
                    }
                }
            }
            case METER_USAGE -> {
                if (priceVersion != null || attemptNo != null) {
                    throw new IllegalArgumentException("meter.usage carries no priceVersion or attemptNo");
                }
                for (var line : lines) {
                    if (line.costNanos() != null) {
                        throw new IllegalArgumentException("meter.usage line " + line.meter() + " carries no costNanos");
                    }
                }
            }
            default -> throw new IllegalArgumentException("type must be ai.call or meter.usage: " + type);
        }
    }
}
