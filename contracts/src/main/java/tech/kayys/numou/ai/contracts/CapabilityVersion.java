package tech.kayys.numou.ai.contracts;

import java.util.Objects;
import java.util.regex.Pattern;

/** Strict semantic version used for capability compatibility checks. */
public record CapabilityVersion(int major, int minor, int patch) {
    private static final Pattern FORMAT = Pattern.compile("(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)");

    public CapabilityVersion {
        if (major < 0 || minor < 0 || patch < 0) {
            throw new IllegalArgumentException("Version components must be non-negative");
        }
    }

    public static CapabilityVersion parse(String value) {
        Objects.requireNonNull(value, "value");
        String normalized = value.trim();
        if (!FORMAT.matcher(normalized).matches()) {
            throw new IllegalArgumentException("Version must use MAJOR.MINOR.PATCH");
        }
        String[] parts = normalized.split("\\.");
        try {
            return new CapabilityVersion(Integer.parseInt(parts[0]),
                    Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("Version component is too large", exception);
        }
    }

    @Override
    public String toString() {
        return major + "." + minor + "." + patch;
    }
}
