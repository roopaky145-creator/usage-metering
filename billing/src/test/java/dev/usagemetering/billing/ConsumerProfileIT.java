package dev.usagemetering.billing;

import static org.assertj.core.api.Assertions.assertThat;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.test.context.ActiveProfiles;

/**
 * ADR-005's consumer process alone, as on AWS: it neither migrates nor validates the schema, so it never fails on
 * a schema the api task hasn't migrated yet (Doc 2 B4.2: Flyway runs at api start). A second context on the same
 * {@link BillingContainers}.
 */
@SpringBootTest
@ActiveProfiles("consumer")
class ConsumerProfileIT implements BillingContainers {

    @Autowired
    ApplicationContext context;

    @Autowired
    Environment environment;

    @Test
    void only_the_consumer_role_is_on() {
        assertThat(environment.getActiveProfiles()).containsExactly("consumer");
    }

    @Test
    void the_consumer_never_migrates() {
        assertThat(context.getBeanNamesForType(Flyway.class)).isEmpty();
    }

    @Test
    void the_consumer_never_validates() {
        var jpaProperties = context.getBean("&entityManagerFactory", LocalContainerEntityManagerFactoryBean.class)
                .getJpaPropertyMap();
        assertThat(jpaProperties.getOrDefault("hibernate.hbm2ddl.auto", "none")).isEqualTo("none");
    }
}
