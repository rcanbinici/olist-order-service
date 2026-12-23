package io.github.rcanbinici.orders.product.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;

/** Catalogue product. The category and all measures can be missing in the source data. */
@Entity
public class Product {

	@Id
	private String id;

	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "category_name")
	private Category category;

	private Integer nameLength;

	private Integer descriptionLength;

	private Integer photosQty;

	// The naming strategy does not split off a single trailing capital: it would give "weightg".
	@Column(name = "weight_g")
	private Integer weightG;

	private Integer lengthCm;

	private Integer heightCm;

	private Integer widthCm;

	protected Product() {
	}

	public Product(String id, Category category, Integer nameLength, Integer descriptionLength, Integer photosQty,
			Integer weightG, Integer lengthCm, Integer heightCm, Integer widthCm) {
		this.id = id;
		this.category = category;
		this.nameLength = nameLength;
		this.descriptionLength = descriptionLength;
		this.photosQty = photosQty;
		this.weightG = weightG;
		this.lengthCm = lengthCm;
		this.heightCm = heightCm;
		this.widthCm = widthCm;
	}

	public String getId() {
		return id;
	}

	public Category getCategory() {
		return category;
	}

	public Integer getNameLength() {
		return nameLength;
	}

	public Integer getDescriptionLength() {
		return descriptionLength;
	}

	public Integer getPhotosQty() {
		return photosQty;
	}

	public Integer getWeightG() {
		return weightG;
	}

	public Integer getLengthCm() {
		return lengthCm;
	}

	public Integer getHeightCm() {
		return heightCm;
	}

	public Integer getWidthCm() {
		return widthCm;
	}

	@Override
	public boolean equals(Object o) {
		return o instanceof Product other && id.equals(other.getId());
	}

	@Override
	public int hashCode() {
		return id.hashCode();
	}

}
