package dev.usagemetering.edge.store;

import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeDefinition;
import software.amazon.awssdk.services.dynamodb.model.BillingMode;
import software.amazon.awssdk.services.dynamodb.model.CreateTableRequest;
import software.amazon.awssdk.services.dynamodb.model.GlobalSecondaryIndex;
import software.amazon.awssdk.services.dynamodb.model.KeySchemaElement;
import software.amazon.awssdk.services.dynamodb.model.KeyType;
import software.amazon.awssdk.services.dynamodb.model.ProjectionType;
import software.amazon.awssdk.services.dynamodb.model.ScalarAttributeType;

/**
 * Doc 1, Step 3, DynamoDB: the two on-demand tables as a test fixture (Doc 2 A0.5).
 * <ul>
 * <li>{@code edge-control}: one string key, {@code pk}. Slice 4 (B4.5) adds the {@code budgets-by-month} index.
 * <li>{@code edge-calls}: one string key, {@code pk}, and two keys-only indexes. {@code open-by-due} on
 * {@code openShard} and {@code openDue}; {@code pending-by-age} on {@code pendingShard} and {@code pendingSince}.
 * The sort keys are numbers: epoch milliseconds, as Doc 1's conventions store every DynamoDB timestamp.
 * <li>Both: TTL on {@code expiresAt} (ADR-008), the same UpdateTimeToLive call CDK makes on AWS.
 * </ul>
 * Tests share these tables in one JVM, so each test owns distinct {@code pk} values and never relies on a table
 * being empty.
 */
final class EdgeTables {

    static final String CONTROL = "edge-control";
    static final String CALLS = "edge-calls";
    static final String OPEN_BY_DUE = "open-by-due";
    static final String PENDING_BY_AGE = "pending-by-age";
    static final String TTL_ATTRIBUTE = "expiresAt";

    private static boolean initialized;

    private EdgeTables() {
    }

    /**
     * Creates both tables and enables their TTL, once per JVM. A second UpdateTimeToLive on an attribute that already
     * has TTL fails with a ValidationException, so later calls do nothing. The flag is set only after every step
     * succeeded, so a failed attempt is retried in full.
     */
    static synchronized void ensureCreated(DynamoDbClient admin) {
        if (initialized) {
            return;
        }
        for (CreateTableRequest table : new CreateTableRequest[] {control(), calls()}) {
            admin.createTable(table);
            admin.waiter().waitUntilTableExists(r -> r.tableName(table.tableName()));
            admin.updateTimeToLive(r -> r.tableName(table.tableName())
                    .timeToLiveSpecification(s -> s.attributeName(TTL_ATTRIBUTE).enabled(true)));
        }
        initialized = true;
    }

    static CreateTableRequest control() {
        return CreateTableRequest.builder()
                .tableName(CONTROL)
                .billingMode(BillingMode.PAY_PER_REQUEST)
                .attributeDefinitions(attribute("pk", ScalarAttributeType.S))
                .keySchema(key("pk", KeyType.HASH))
                .build();
    }

    static CreateTableRequest calls() {
        return CreateTableRequest.builder()
                .tableName(CALLS)
                .billingMode(BillingMode.PAY_PER_REQUEST)
                .attributeDefinitions(
                        attribute("pk", ScalarAttributeType.S),
                        attribute("openShard", ScalarAttributeType.S),
                        attribute("openDue", ScalarAttributeType.N),
                        attribute("pendingShard", ScalarAttributeType.S),
                        attribute("pendingSince", ScalarAttributeType.N))
                .keySchema(key("pk", KeyType.HASH))
                .globalSecondaryIndexes(
                        keysOnly(OPEN_BY_DUE, "openShard", "openDue"),
                        keysOnly(PENDING_BY_AGE, "pendingShard", "pendingSince"))
                .build();
    }

    private static GlobalSecondaryIndex keysOnly(String name, String partitionKey, String sortKey) {
        return GlobalSecondaryIndex.builder()
                .indexName(name)
                .keySchema(key(partitionKey, KeyType.HASH), key(sortKey, KeyType.RANGE))
                .projection(p -> p.projectionType(ProjectionType.KEYS_ONLY))
                .build();
    }

    static AttributeDefinition attribute(String name, ScalarAttributeType type) {
        return AttributeDefinition.builder().attributeName(name).attributeType(type).build();
    }

    static KeySchemaElement key(String name, KeyType type) {
        return KeySchemaElement.builder().attributeName(name).keyType(type).build();
    }
}
