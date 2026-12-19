package tech.kayys.numou.ai.core.invocation;

import java.util.Objects;

/** Typed failure emitted by a domain adapter; messages are never exposed as public diagnostics. */
public final class DomainOperationException extends RuntimeException {
    public enum Category { VALIDATION, REJECTED, CONFLICT, UNAVAILABLE, TIMEOUT, CANCELLED, UNKNOWN }
    private final Category category;
    private final boolean retryable;

    public DomainOperationException(Category category, boolean retryable, Throwable cause) {
        super(Objects.requireNonNull(category, "category").name(), cause);
        this.category = category;
        this.retryable = retryable;
        if ((category == Category.VALIDATION || category == Category.REJECTED
                || category == Category.CONFLICT || category == Category.CANCELLED)
                && retryable) {
            throw new IllegalArgumentException("Permanent domain outcomes cannot be marked retryable");
        }
    }

    public Category category() { return category; }
    public boolean retryable() { return retryable; }
}
