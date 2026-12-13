package com.rpodd.cloudscale.validation;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import tools.jackson.databind.JsonNode;

public class PayloadValidator implements ConstraintValidator<ValidPayload, JsonNode> {

    @Override
    public boolean isValid(JsonNode payload, ConstraintValidatorContext context) {
        // Check if the payload is a non-empty JSON object

        if (payload == null) {
            return true;
        }

        return payload.isObject() && !payload.isEmpty();
    }
}
