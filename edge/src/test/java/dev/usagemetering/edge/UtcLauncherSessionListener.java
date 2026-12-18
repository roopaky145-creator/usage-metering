package dev.usagemetering.edge;

import java.time.ZoneOffset;
import java.util.TimeZone;

import org.junit.platform.launcher.LauncherSession;
import org.junit.platform.launcher.LauncherSessionListener;

/**
 * CLAUDE.md "Pin UTC": every edge test JVM, Maven or IDE, runs in UTC before the first test class loads.
 * Registered in {@code META-INF/services}; Surefire's {@code -Duser.timezone=UTC} is only the backstop.
 */
public class UtcLauncherSessionListener implements LauncherSessionListener {

    @Override
    public void launcherSessionOpened(LauncherSession session) {
        TimeZone.setDefault(TimeZone.getTimeZone(ZoneOffset.UTC));
    }
}
