/**
 * The Kafka listener, the batch transaction, dead-lettering.
 * <p>Doc 1 package rule, checked by {@code BillingArchitectureTest}: never imports jakarta.persistence; the only
 * billing package that imports the Kafka client.
 */
package dev.usagemetering.billing.consumer;
