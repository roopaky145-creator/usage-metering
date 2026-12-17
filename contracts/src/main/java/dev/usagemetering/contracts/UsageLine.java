package dev.usagemetering.contracts;

import java.util.Objects;

/**
 * One metered quantity in a {@link UsageEvent}.
 *
 * <p>Component names are the JSON field names, so each app's {@code JsonMapper} maps this record
 * without annotations. Add no {@code getX()} or {@code isX()} methods: Jackson would write them as
 * extra fields.
 *
 * @param meter     the meter code, such as {@code nova-micro.input_tokens} or {@code storage.gb_hours}
 * @param quantity  units of the meter, zero or more. A {@code Long}, so a missing quantity fails
 *                  instead of reading as 0
 * @param costNanos edge's list-price cost in nano-dollars. Required on an {@code ai.call} line;
 *                  absent on a {@code meter.usage} line, which billing prices from its meter table
 */
public record UsageLine(String meter, Long quantity, Long costNanos) {

    public UsageLine {
        Objects.requireNonNull(meter, "meter");
        Objects.requireNonNull(quantity, "quantity");
        if (meter.isBlank()) {
            throw new IllegalArgumentException("meter must not be blank");
        }
        if (quantity < 0) {
            throw new IllegalArgumentException("quantity must not be negative: " + quantity);
        }
        if (costNanos != null && costNanos < 0) {
            throw new IllegalArgumentException("costNanos must not be negative: " + costNanos);
        }
    }
}
