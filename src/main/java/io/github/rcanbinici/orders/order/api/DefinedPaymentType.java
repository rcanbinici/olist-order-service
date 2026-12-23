package io.github.rcanbinici.orders.order.api;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import io.github.rcanbinici.orders.order.domain.PaymentType;
import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;

/** Rejects "not_defined": it exists only because some imported payments have no known type. */
@Target({ ElementType.FIELD, ElementType.PARAMETER })
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = DefinedPaymentType.Validator.class)
@interface DefinedPaymentType {

	String message() default "must be a defined payment type";

	Class<?>[] groups() default {};

	Class<? extends Payload>[] payload() default {};

	class Validator implements ConstraintValidator<DefinedPaymentType, PaymentType> {

		@Override
		public boolean isValid(PaymentType type, ConstraintValidatorContext context) {
			return type != PaymentType.NOT_DEFINED;
		}

	}

}
