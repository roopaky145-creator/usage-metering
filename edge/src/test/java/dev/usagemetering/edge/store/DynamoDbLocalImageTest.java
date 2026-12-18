package dev.usagemetering.edge.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Keeps the Testcontainers DynamoDB Local on compose.yaml's image tag and container port (ADR-006 pins one 3.x
 * image). Reading {@link DynamoDbLocal}'s constants starts no container, so this stays a Surefire unit test.
 */
class DynamoDbLocalImageTest {

    @Test
    void fixtureUsesComposeImageAndPort() throws IOException {
        String dynamodb = composeService("dynamodb");

        assertThat(single(dynamodb, "(?m)^ {4}image: *(\\S+) *$")).isEqualTo(DynamoDbLocal.IMAGE);
        assertThat(single(dynamodb, "\"127\\.0\\.0\\.1:\\d+:(\\d+)\"")).isEqualTo(String.valueOf(DynamoDbLocal.PORT));
    }

    /** The service's block: from its two-space-indented name to the next top-level or service key. */
    private static String composeService(String name) throws IOException {
        // Maven runs tests from edge/; an IDE may run them from the repository root.
        Path compose = Stream.of(Path.of("../compose.yaml"), Path.of("compose.yaml"))
                .filter(Files::isRegularFile)
                .findFirst()
                .orElseThrow(() -> new AssertionError("compose.yaml not found from " + Path.of("").toAbsolutePath()));
        String yaml = Files.readString(compose);
        Matcher block = Pattern.compile("(?ms)^  " + name + ":\\n(.*?)(?=^ {0,2}\\S)").matcher(yaml);
        assertThat(block.find()).as("service %s in %s", name, compose).isTrue();
        return block.group(1);
    }

    private static String single(String text, String regex) {
        Matcher m = Pattern.compile(regex).matcher(text);
        assertThat(m.find()).as("%s in%n%s", regex, text).isTrue();
        String value = m.group(1);
        assertThat(m.find()).as("a second match for %s", regex).isFalse();
        return value;
    }
}
