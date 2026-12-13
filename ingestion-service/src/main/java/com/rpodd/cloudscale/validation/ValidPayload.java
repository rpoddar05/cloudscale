package com.rpodd.cloudscale.validation;


import jakarta.validation.Constraint;
import jakarta.validation.Payload;

import java.lang.annotation.*;

@Documented
@Constraint(validatedBy = PayloadValidator.class) //Registers it as a Bean Validation constraint and links its validator.
@Target({ElementType.FIELD, ElementType.PARAMETER})
@Retention(RetentionPolicy.RUNTIME) //Makes the annotation available at runtime.
public @interface ValidPayload {

    String message() default "Payload must be a non-empty JSON object";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}