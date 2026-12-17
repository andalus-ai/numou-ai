package tech.kayys.numou.ai.contracts;

import java.util.Objects;
import java.util.regex.Pattern;

/** Stable, provider-neutral identifier for a Numou AI capability. */
public record CapabilityId(String value) {
    private static final Pattern FORMAT = Pattern.compile("[a-z][a-z0-9]*(?:[.-][a-z0-9]+)*");

    public CapabilityId {
        Objects.requireNonNull(value, "value");
        value = value.trim();
        if (value.length() > 96 || !FORMAT.matcher(value).matches()) {
            throw new IllegalArgumentException("Invalid capability ID: " + value);
        }
    }
}
