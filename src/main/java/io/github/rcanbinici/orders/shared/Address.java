package io.github.rcanbinici.orders.shared;

import jakarta.persistence.Embeddable;

/** Zip code prefix, city and state: the only address data Olist publishes. */
@Embeddable
public record Address(String zipCodePrefix, String city, String state) {
}
