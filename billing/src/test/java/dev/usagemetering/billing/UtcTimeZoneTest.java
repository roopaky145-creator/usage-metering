package dev.usagemetering.billing;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.TimeZone;

import org.junit.jupiter.api.Test;

/** Proves {@link UtcLauncherSessionListener} ran, even when the JVM starts in another zone. */
class UtcTimeZoneTest {

    @Test
    void the_test_jvm_runs_in_utc() {
        assertThat(TimeZone.getDefault().getID()).isEqualTo("UTC");
    }
}
