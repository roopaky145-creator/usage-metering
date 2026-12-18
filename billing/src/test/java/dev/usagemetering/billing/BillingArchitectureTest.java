package dev.usagemetering.billing;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideOutsideOfPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/**
 * Doc 1, Step 3, Repository layout: billing's four package rules, ADR-005's "no JPA in the consumer's packages" and
 * "billing never touches DynamoDB" (invariant 4), and a cycle check in which every billing package, the root
 * included, is a slice. Production classes only.
 * <p>archRule.failOnEmptyShould keeps its default (true), so a rule whose package matches nothing fails. Each package
 * therefore has a compiled package-info ({@code -Xpkginfo:always}) until it holds code.
 */
@AnalyzeClasses(packages = "dev.usagemetering.billing", importOptions = ImportOption.DoNotIncludeTests.class)
class BillingArchitectureTest {

    private static final String BILLING = "dev.usagemetering.billing..";
    private static final String CONSUMER = "dev.usagemetering.billing.consumer..";
    private static final String CATALOG = "dev.usagemetering.billing.catalog..";
    private static final String INVOICING = "dev.usagemetering.billing.invoicing..";
    private static final String API = "dev.usagemetering.billing.api..";
    private static final String KAFKA_CLIENT = "org.apache.kafka..";
    private static final String SPRING_KAFKA = "org.springframework.kafka..";

    /**
     * ADR-005's "JPA": Jakarta Persistence, Hibernate ORM, Spring Data JPA and Spring ORM's JPA support. Hibernate
     * Validator shares the org.hibernate root but is Bean Validation, not JPA (the same reading as edge's rule).
     */
    private static final DescribedPredicate<JavaClass> JPA = resideInAnyPackage(
                    "jakarta.persistence..", "org.springframework.data.jpa..", "org.springframework.orm.jpa..")
            .or(resideInAPackage("org.hibernate..").and(not(resideInAPackage("org.hibernate.validator.."))))
            .as("are Jakarta Persistence, Hibernate ORM, Spring Data JPA or Spring ORM JPA classes");

    /** ADR-005: the DynamoDB SDK, low-level or Enhanced. The rest of the AWS SDK stays open for B4.6's SSM read. */
    private static final DescribedPredicate<JavaClass> DYNAMODB = resideInAnyPackage(
                    "software.amazon.awssdk.services.dynamodb..", "software.amazon.awssdk.enhanced.dynamodb..")
            .as("are DynamoDB SDK classes");

    @ArchTest
    static final ArchRule consumer_uses_no_jpa = noClasses()
            .that().resideInAPackage(CONSUMER)
            .should().dependOnClassesThat(JPA)
            .because("Doc 1: billing.consumer never imports jakarta.persistence; ADR-005: no JPA in the consumer's packages");

    @ArchTest
    static final ArchRule only_consumer_imports_the_kafka_client = noClasses()
            .that().resideOutsideOfPackage(CONSUMER)
            .should().dependOnClassesThat().resideInAnyPackage(KAFKA_CLIENT, SPRING_KAFKA)
            .because("Doc 1: billing.consumer is the only billing package that imports the Kafka client");

    @ArchTest
    static final ArchRule catalog_never_imports_consumer = noClasses()
            .that().resideInAPackage(CATALOG)
            .should().dependOnClassesThat().resideInAPackage(CONSUMER)
            .because("Doc 1: billing.catalog never imports billing.consumer");

    @ArchTest
    static final ArchRule invoicing_never_imports_consumer = noClasses()
            .that().resideInAPackage(INVOICING)
            .should().dependOnClassesThat().resideInAPackage(CONSUMER)
            .because("Doc 1: billing.invoicing never imports billing.consumer");

    @ArchTest
    static final ArchRule api_calls_only_catalog_and_invoicing = classes()
            .that().resideInAPackage(API)
            .should().onlyDependOnClassesThat(resideOutsideOfPackage(BILLING).or(resideInAnyPackage(API, CATALOG, INVOICING)))
            .because("Doc 1: billing.api calls only billing.catalog and billing.invoicing, so never the root or billing.consumer");

    @ArchTest
    static final ArchRule billing_never_touches_dynamodb = noClasses()
            .that().resideInAPackage(BILLING)
            .should().dependOnClassesThat(DYNAMODB)
            .because("ADR-005 and invariant 4: billing owns PostgreSQL only and reaches edge only through Kafka");

    @ArchTest
    static final ArchRule billing_packages_are_free_of_cycles = slices()
            .matching("dev.usagemetering.(**)")      // each package is a slice: billing, billing.api, billing.catalog, …
            .should().beFreeOfCycles()
            .because("Doc 1: each app's packages are free of cycles");
}
