package io.github.rcanbinici.orders.order.api;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.time.Instant;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;

/** An Instant can hold years that PostgreSQL's timestamptz cannot; those would fail in the database. */
@Target({ ElementType.FIELD, ElementType.PARAMETER })
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = StorableInstant.Validator.class)
@interface StorableInstant {

	String message() default "must be between the years 0001 and 9999";

	Class<?>[] groups() default {};

	Class<? extends Payload>[] payload() default {};

	class Validator implements ConstraintValidator<StorableInstant, Instant> {

		private static final Instant MIN = Instant.parse("0001-01-01T00:00:00Z");

		private static final Instant MAX = Instant.parse("9999-12-31T23:59:59.999999999Z");

		@Override
		public boolean isValid(Instant instant, ConstraintValidatorContext context) {
			return instant == null || !(instant.isBefore(MIN) || instant.isAfter(MAX));
		}

	}

}
