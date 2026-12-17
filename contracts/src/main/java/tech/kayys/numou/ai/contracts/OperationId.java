package tech.kayys.numou.ai.contracts;

import java.util.Objects;
import java.util.regex.Pattern;

/** Stable identifier for an operation exposed by a capability. */
public record OperationId(String value) {
    private static final Pattern FORMAT = Pattern.compile("[a-z][a-z0-9]*(?:[.-][a-z0-9]+)*");

    public OperationId {
        Objects.requireNonNull(value, "value");
        value = value.trim();
        if (value.length() > 96 || !FORMAT.matcher(value).matches()) {
            throw new IllegalArgumentException("Invalid operation ID: " + value);
        }
    }
}
