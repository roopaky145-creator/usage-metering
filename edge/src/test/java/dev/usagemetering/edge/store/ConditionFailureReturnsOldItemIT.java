package dev.usagemetering.edge.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;
import software.amazon.awssdk.services.dynamodb.model.ReturnValuesOnConditionCheckFailure;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemRequest;

/**
 * ADR-004 and ADR-008 rest on this: a write whose condition fails, sent with
 * {@code ReturnValuesOnConditionCheckFailure=ALL_OLD}, gets the item as it stood, and gets no item when there was
 * none. DynamoDB Local does this from 2.2.0 (Doc 1 asks to pin a 3.x image and keep this test).
 * <p>The expressions here are deliberately generic, not Doc 1's writes, which arrive with A2.1 and A2.2. Every write
 * still follows Doc 1's rules: ALL_OLD, and every attribute name through ExpressionAttributeNames.
 */
class ConditionFailureReturnsOldItemIT {

    private static final DynamoDbClient DB = DynamoDbLocal.dataClient();

    @BeforeAll
    static void createTables() {
        EdgeTables.ensureCreated(DynamoDbLocal.adminClient());
    }

    @Test
    void failedUpdateReturnsTheItemAsItStood() {
        Map<String, AttributeValue> seeded = Map.of(
                "pk", s("cust#c-update"),
                "status", s("ACTIVE"),
                "limitNanos", n("5000000000"),
                "version", n("3"));
        putNew(EdgeTables.CONTROL, seeded);

        UpdateItemRequest update = UpdateItemRequest.builder()
                .tableName(EdgeTables.CONTROL)
                .key(Map.of("pk", s("cust#c-update")))
                .updateExpression("SET #s = :new, #v = :v")
                .conditionExpression("#s = :expected")
                .expressionAttributeNames(Map.of("#s", "status", "#v", "version"))   // status is a reserved word
                .expressionAttributeValues(Map.of(":new", s("SUSPENDED"), ":v", n("4"), ":expected", s("CLOSED")))
                .returnValuesOnConditionCheckFailure(ReturnValuesOnConditionCheckFailure.ALL_OLD)
                .build();

        assertThatExceptionOfType(ConditionalCheckFailedException.class)
                .isThrownBy(() -> DB.updateItem(update))
                .satisfies(e -> {
                    assertThat(e.hasItem()).isTrue();
                    assertThat(e.item()).isEqualTo(seeded);
                });
    }

    @Test
    void failedPutReturnsTheExistingItem() {
        Map<String, AttributeValue> first = Map.of(
                "pk", s("usage#r-put"),
                "status", s("IN_PROGRESS"),
                "attemptId", s("AAAAAAAAAAA"),
                "attemptNo", n("1"));
        putNew(EdgeTables.CALLS, first);

        Map<String, AttributeValue> second = Map.of(
                "pk", s("usage#r-put"),
                "status", s("IN_PROGRESS"),
                "attemptId", s("BBBBBBBBBBB"),
                "attemptNo", n("2"));

        assertThatExceptionOfType(ConditionalCheckFailedException.class)
                .isThrownBy(() -> putNew(EdgeTables.CALLS, second))
                .satisfies(e -> {
                    assertThat(e.hasItem()).isTrue();
                    assertThat(e.item()).isEqualTo(first);
                });
    }

    @Test
    void failedConditionOnAMissingItemReturnsNoItemAndCreatesNothing() {
        Map<String, AttributeValue> key = Map.of("pk", s("cust#c-missing"));
        UpdateItemRequest update = UpdateItemRequest.builder()
                .tableName(EdgeTables.CONTROL)
                .key(key)
                .updateExpression("SET #s = :s")
                .conditionExpression("attribute_exists(#pk)")   // without it, UpdateItem would create the item
                .expressionAttributeNames(Map.of("#s", "status", "#pk", "pk"))
                .expressionAttributeValues(Map.of(":s", s("SUSPENDED")))
                .returnValuesOnConditionCheckFailure(ReturnValuesOnConditionCheckFailure.ALL_OLD)
                .build();

        assertThatExceptionOfType(ConditionalCheckFailedException.class)
                .isThrownBy(() -> DB.updateItem(update))
                .satisfies(e -> {
                    assertThat(e.hasItem()).isFalse();
                    assertThat(e.item()).isEmpty();
                });
        assertThat(DB.getItem(r -> r.tableName(EdgeTables.CONTROL).key(key).consistentRead(true)).hasItem())
                .isFalse();
    }

    /** A put that only creates: it fails, returning the existing item, when the key is already taken. */
    private static void putNew(String table, Map<String, AttributeValue> item) {
        DB.putItem(PutItemRequest.builder()
                .tableName(table)
                .item(item)
                .conditionExpression("attribute_not_exists(#pk)")
                .expressionAttributeNames(Map.of("#pk", "pk"))
                .returnValuesOnConditionCheckFailure(ReturnValuesOnConditionCheckFailure.ALL_OLD)
                .build());
    }

    private static AttributeValue s(String value) {
        return AttributeValue.fromS(value);
    }

    private static AttributeValue n(String value) {
        return AttributeValue.fromN(value);
    }
}
