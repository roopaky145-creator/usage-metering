package dev.usagemetering.edge.store;

import static dev.usagemetering.edge.store.EdgeTables.attribute;
import static dev.usagemetering.edge.store.EdgeTables.key;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.BillingMode;
import software.amazon.awssdk.services.dynamodb.model.GlobalSecondaryIndexDescription;
import software.amazon.awssdk.services.dynamodb.model.KeyType;
import software.amazon.awssdk.services.dynamodb.model.ProjectionType;
import software.amazon.awssdk.services.dynamodb.model.ScalarAttributeType;
import software.amazon.awssdk.services.dynamodb.model.TableDescription;
import software.amazon.awssdk.services.dynamodb.model.TimeToLiveDescription;
import software.amazon.awssdk.services.dynamodb.model.TimeToLiveStatus;

/** The fixture's tables, read back from DynamoDB Local, match Doc 1's Step 3 exactly. */
class EdgeTablesIT {

    private static final DynamoDbClient ADMIN = DynamoDbLocal.adminClient();

    @BeforeAll
    static void createTables() {
        EdgeTables.ensureCreated(ADMIN);
    }

    @Test
    void edgeControlIsOnDemandWithOneStringKeyAndNoIndexes() {
        TableDescription table = describe(EdgeTables.CONTROL);

        assertThat(table.billingModeSummary().billingMode()).isEqualTo(BillingMode.PAY_PER_REQUEST);
        assertThat(table.keySchema()).containsExactly(key("pk", KeyType.HASH));
        assertThat(table.attributeDefinitions()).containsExactly(attribute("pk", ScalarAttributeType.S));
        assertThat(table.globalSecondaryIndexes()).isEmpty();
    }

    @Test
    void edgeCallsIsOnDemandWithOneStringKeyAndTwoKeysOnlyIndexes() {
        TableDescription table = describe(EdgeTables.CALLS);

        assertThat(table.billingModeSummary().billingMode()).isEqualTo(BillingMode.PAY_PER_REQUEST);
        assertThat(table.keySchema()).containsExactly(key("pk", KeyType.HASH));
        assertThat(table.attributeDefinitions()).containsExactlyInAnyOrder(
                attribute("pk", ScalarAttributeType.S),
                attribute("openShard", ScalarAttributeType.S),
                attribute("openDue", ScalarAttributeType.N),
                attribute("pendingShard", ScalarAttributeType.S),
                attribute("pendingSince", ScalarAttributeType.N));
        assertThat(table.globalSecondaryIndexes())
                .extracting(GlobalSecondaryIndexDescription::indexName)
                .containsExactlyInAnyOrder(EdgeTables.OPEN_BY_DUE, EdgeTables.PENDING_BY_AGE);

        assertKeysOnly(index(table, EdgeTables.OPEN_BY_DUE), "openShard", "openDue");
        assertKeysOnly(index(table, EdgeTables.PENDING_BY_AGE), "pendingShard", "pendingSince");
    }

    @ParameterizedTest
    @ValueSource(strings = {EdgeTables.CONTROL, EdgeTables.CALLS})
    void ttlIsEnabledOnExpiresAt(String tableName) {
        TimeToLiveDescription ttl = ADMIN.describeTimeToLive(r -> r.tableName(tableName)).timeToLiveDescription();

        assertThat(ttl.timeToLiveStatus()).isEqualTo(TimeToLiveStatus.ENABLED);
        assertThat(ttl.attributeName()).isEqualTo(EdgeTables.TTL_ATTRIBUTE);
    }

    private static void assertKeysOnly(GlobalSecondaryIndexDescription index, String partitionKey, String sortKey) {
        assertThat(index.keySchema()).containsExactly(key(partitionKey, KeyType.HASH), key(sortKey, KeyType.RANGE));
        assertThat(index.projection().projectionType()).isEqualTo(ProjectionType.KEYS_ONLY);
    }

    private static TableDescription describe(String tableName) {
        return ADMIN.describeTable(r -> r.tableName(tableName)).table();
    }

    private static GlobalSecondaryIndexDescription index(TableDescription table, String name) {
        return table.globalSecondaryIndexes().stream()
                .filter(i -> i.indexName().equals(name))
                .findFirst()
                .orElseThrow();
    }
}
