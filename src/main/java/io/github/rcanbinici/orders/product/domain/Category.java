package io.github.rcanbinici.orders.product.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

/** Product category, identified by its Portuguese name. */
@Entity
public class Category {

	@Id
	private String name;

	private String nameEn;

	protected Category() {
	}

	public Category(String name, String nameEn) {
		this.name = name;
		this.nameEn = nameEn;
	}

	public String getName() {
		return name;
	}

	public String getNameEn() {
		return nameEn;
	}

	@Override
	public boolean equals(Object o) {
		return o instanceof Category other && name.equals(other.getName());
	}

	@Override
	public int hashCode() {
		return name.hashCode();
	}

}
