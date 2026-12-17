package tech.kayys.numou.ai.contracts;

/** Risk metadata; it informs policy evaluation but is not an authorization decision. */
public enum RiskClass {
    LOW,
    MEDIUM,
    HIGH,
    CRITICAL
}
