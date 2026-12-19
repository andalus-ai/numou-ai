package tech.kayys.numou.ai.core.invocation;

/** Cooperative cancellation signal supplied by a trusted transport/runtime adapter. */
@FunctionalInterface
public interface CancellationSignal {
    CancellationSignal NONE = () -> false;
    boolean isCancellationRequested();
}
