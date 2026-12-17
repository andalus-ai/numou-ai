package tech.kayys.numou.ai.core.port;

import tech.kayys.numou.ai.contracts.ExecutionId;
import tech.kayys.numou.ai.contracts.RequestContext;

/**
 * Application port for delegating generic agent execution to an external runtime.
 * Implementations belong in optional runtime adapters, not in this module.
 */
public interface AgentExecutionPort {
    Submission submit(ExecutionCommand command, RequestContext context);

    record ExecutionCommand(String agentId, String agentVersion, String inputSchemaVersion, String inputJson) {
        public ExecutionCommand {
            if (agentId == null || agentId.isBlank()) {
                throw new IllegalArgumentException("agentId must not be blank");
            }
            if (agentVersion == null || agentVersion.isBlank()) {
                throw new IllegalArgumentException("agentVersion must not be blank");
            }
            if (inputSchemaVersion == null || inputSchemaVersion.isBlank()) {
                throw new IllegalArgumentException("inputSchemaVersion must not be blank");
            }
            if (inputJson == null || inputJson.isBlank()) {
                throw new IllegalArgumentException("inputJson must not be blank");
            }
        }
    }

    record Submission(ExecutionId executionId, boolean duplicate) {
        public Submission {
            if (executionId == null) {
                throw new IllegalArgumentException("executionId must not be null");
            }
        }
    }
}
