package io.github.rcanbinici.orders.customer.domain;

import io.github.rcanbinici.orders.shared.Address;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

/** A real person, identified by Olist's customer_unique_id. The address is the last known one and can be null. */
@Entity
public class Customer {

	@Id
	private String id;

	@Embedded
	private Address address;

	protected Customer() {
	}

	public Customer(String id, Address address) {
		this.id = id;
		this.address = address;
	}

	public String getId() {
		return id;
	}

	public Address getAddress() {
		return address;
	}

	@Override
	public boolean equals(Object o) {
		return o instanceof Customer other && id.equals(other.getId());
	}

	@Override
	public int hashCode() {
		return id.hashCode();
	}

}
