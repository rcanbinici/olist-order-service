package io.github.rcanbinici.orders.seller.domain;

import io.github.rcanbinici.orders.shared.Address;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

/** Marketplace seller. */
@Entity
public class Seller {

	@Id
	private String id;

	@Embedded
	private Address address;

	protected Seller() {
	}

	public Seller(String id, Address address) {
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
		return o instanceof Seller other && id.equals(other.getId());
	}

	@Override
	public int hashCode() {
		return id.hashCode();
	}

}
