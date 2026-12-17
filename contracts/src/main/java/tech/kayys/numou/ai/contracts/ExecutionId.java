package tech.kayys.numou.ai.contracts;

import java.util.Objects;

/** Opaque identifier for a Numou AI execution. */
public record ExecutionId(String value) {
    public ExecutionId {
        Objects.requireNonNull(value, "value");
        value = value.trim();
        if (value.isEmpty() || value.length() > 128) {
            throw new IllegalArgumentException("Execution ID must contain 1..128 characters");
        }
    }
}
