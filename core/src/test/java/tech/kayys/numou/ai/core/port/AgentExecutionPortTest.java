package tech.kayys.numou.ai.core.port;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AgentExecutionPortTest {
    @Test
    void rejectsBlankAgentIdentity() {
        assertThrows(IllegalArgumentException.class,
                () -> new AgentExecutionPort.ExecutionCommand(" ", "1.0", "1", "{}"));
    }

    @Test
    void acceptsTypedExecutionCommand() {
        var command = new AgentExecutionPort.ExecutionCommand("finance.assistant", "1.0", "1", "{\"query\":\"balance\"}");
        assertEquals("finance.assistant", command.agentId());
    }
}
