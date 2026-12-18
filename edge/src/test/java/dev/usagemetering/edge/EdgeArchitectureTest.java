package dev.usagemetering.edge;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/**
 * Doc 1, Step 3, Repository layout: edge's six package rules, ADR-005's "no PostgreSQL or JPA classes in edge",
 * ADR-006's low-level DynamoDbClient (no Enhanced Client), and a cycle check in which every edge package, the root
 * included, is a slice. Production classes only.
 * <p>archRule.failOnEmptyShould keeps its default (true), so a rule whose package matches nothing fails. Each package
 * therefore has a compiled package-info ({@code -Xpkginfo:always}) until it holds code.
 */
@AnalyzeClasses(packages = "dev.usagemetering.edge", importOptions = ImportOption.DoNotIncludeTests.class)
class EdgeArchitectureTest {

    private static final String AWS_SDK = "software.amazon.awssdk..";
    private static final String DYNAMODB_SDK = "software.amazon.awssdk.services.dynamodb..";
    private static final String BEDROCK_SDK = "software.amazon.awssdk.services.bedrock*..";   // bedrock, bedrockruntime, …
    private static final String DYNAMODB_ENHANCED_CLIENT = "software.amazon.awssdk.enhanced.dynamodb..";
    private static final String KAFKA_CLIENT = "org.apache.kafka..";
    private static final String SPRING_KAFKA = "org.springframework.kafka..";

    /**
     * ADR-005's "PostgreSQL or JPA": the driver, Jakarta Persistence, Hibernate ORM and Spring Data JPA.
     * Hibernate Validator shares the org.hibernate root but is Bean Validation, not JPA.
     */
    private static final DescribedPredicate<JavaClass> POSTGRESQL_OR_JPA = resideInAnyPackage(
                    "org.postgresql..", "jakarta.persistence..", "org.springframework.data.jpa..")
            .or(resideInAPackage("org.hibernate..").and(not(resideInAPackage("org.hibernate.validator.."))))
            .as("are PostgreSQL, Jakarta Persistence, Hibernate ORM or Spring Data JPA classes");

    @ArchTest
    static final ArchRule api_has_no_aws_sdk_or_kafka_classes = noClasses()
            .that().resideInAPackage("dev.usagemetering.edge.api..")
            .should().dependOnClassesThat().resideInAnyPackage(AWS_SDK, KAFKA_CLIENT, SPRING_KAFKA)
            .because("Doc 1: edge.api has no AWS SDK or Kafka classes");

    @ArchTest
    static final ArchRule call_reaches_aws_only_through_store_and_model = noClasses()
            .that().resideInAPackage("dev.usagemetering.edge.call..")
            .should().dependOnClassesThat().resideInAPackage(AWS_SDK)
            .because("Doc 1: edge.call reaches AWS only through edge.store and edge.model");

    @ArchTest
    static final ArchRule only_store_imports_the_dynamodb_sdk = noClasses()
            .that().resideOutsideOfPackage("dev.usagemetering.edge.store..")
            .should().dependOnClassesThat().resideInAPackage(DYNAMODB_SDK)
            .because("Doc 1: edge.store is the only package that imports the DynamoDB SDK");

    @ArchTest
    static final ArchRule edge_uses_only_the_low_level_dynamodb_client = noClasses()
            .that().resideInAPackage("dev.usagemetering.edge..")
            .should().dependOnClassesThat().resideInAPackage(DYNAMODB_ENHANCED_CLIENT)
            .because("ADR-006: DynamoDB through the low-level DynamoDbClient, so every condition expression stays visible in code");

    @ArchTest
    static final ArchRule only_model_imports_the_bedrock_sdk = noClasses()
            .that().resideOutsideOfPackage("dev.usagemetering.edge.model..")
            .should().dependOnClassesThat().resideInAPackage(BEDROCK_SDK)
            .because("Doc 1: edge.model is the only package that imports the Bedrock SDK");

    @ArchTest
    static final ArchRule only_events_imports_the_kafka_client = noClasses()
            .that().resideOutsideOfPackage("dev.usagemetering.edge.events..")
            .should().dependOnClassesThat().resideInAnyPackage(KAFKA_CLIENT, SPRING_KAFKA)
            .because("Doc 1: edge.events is the only edge package that imports the Kafka client");

    @ArchTest
    static final ArchRule ingest_sends_only_through_events = noClasses()
            .that().resideInAPackage("dev.usagemetering.edge.ingest..")
            .should().dependOnClassesThat().resideInAnyPackage(KAFKA_CLIENT, SPRING_KAFKA)
            .because("Doc 1: edge.ingest sends only through edge.events");

    @ArchTest
    static final ArchRule edge_has_no_postgresql_or_jpa_classes = noClasses()
            .that().resideInAPackage("dev.usagemetering.edge..")
            .should().dependOnClassesThat(POSTGRESQL_OR_JPA)
            .because("ADR-005 and invariant 4: edge owns DynamoDB only and reaches billing only through Kafka");

    @ArchTest
    static final ArchRule edge_packages_are_free_of_cycles = slices()
            .matching("dev.usagemetering.(**)")      // each package is a slice: edge, edge.api, edge.call, …
            .should().beFreeOfCycles()
            .because("Doc 1: each app's packages are free of cycles");
}
