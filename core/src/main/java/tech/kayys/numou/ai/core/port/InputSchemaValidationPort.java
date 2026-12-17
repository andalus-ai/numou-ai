package tech.kayys.numou.ai.core.port;

import tech.kayys.numou.ai.contracts.OperationDescriptor;

/**
 * Validates input against a trusted, versioned schema registry.
 * Implementations must impose parser depth/token limits and must never resolve
 * schema definitions supplied by the request or model.
 */
@FunctionalInterface
public interface InputSchemaValidationPort {
    ValidationResult validate(String inputJson, String schemaId, String schemaVersion);

    record ValidationResult(boolean valid, String errorCode) {
        public ValidationResult {
            if (valid && errorCode != null) {
                throw new IllegalArgumentException("A valid result cannot contain an error code");
            }
            if (!valid && (errorCode == null || errorCode.isBlank())) {
                throw new IllegalArgumentException("An invalid result requires a safe error code");
            }
        }

        public static ValidationResult accepted() { return new ValidationResult(true, null); }
        public static ValidationResult invalid(String safeErrorCode) {
            return new ValidationResult(false, safeErrorCode);
        }
    }
}
