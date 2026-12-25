package tech.kayys.numou.ai.postgres;

import tech.kayys.numou.ai.contracts.CapabilityId;
import tech.kayys.numou.ai.contracts.InvocationIdentity;
import tech.kayys.numou.ai.contracts.OperationId;
import tech.kayys.numou.ai.contracts.RequestFingerprint;
import tech.kayys.numou.ai.core.port.CapabilityOperationPort;
import tech.kayys.numou.ai.core.port.InvocationRecoveryPort;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * PostgreSQL implementation of the recovery/reconciliation port.
 *
 * Candidate reads are bounded and use database time. Reconciliation is a
 * compare-and-set against the candidate's complete ownership tuple, so two
 * recovery workers cannot both apply an outcome. The supplied outcome must
 * originate from the authoritative domain transaction/outbox owner.
 */
public final class PostgresInvocationRecoveryStore implements InvocationRecoveryPort {
    private static final int MAX_RESULT_BYTES = 1_048_576;
    private final DataSource dataSource;

    public PostgresInvocationRecoveryStore(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
    }

    @Override
    public List<RecoveryCandidate> findExpiredClaims(Instant ignoredNow, int limit) {
        if (limit < 1 || limit > 1_000) {
            throw new IllegalArgumentException("limit must be between 1 and 1000");
        }
        return transaction(connection -> {
            List<RecoveryCandidate> candidates = new ArrayList<>();
            try (PreparedStatement query = connection.prepareStatement("""
                    SELECT tenant_id, idempotency_key, capability_id, operation_id,
                           request_fingerprint, claim_id, fencing_token, state, lease_expires_at
                      FROM numou_ai_invocation_lease
                     WHERE state IN ('DISPATCH_STARTED', 'OUTCOME_UNKNOWN')
                       AND lease_expires_at <= clock_timestamp()
                     ORDER BY lease_expires_at
                     LIMIT ?
                    """)) {
                query.setInt(1, limit);
                try (ResultSet rs = query.executeQuery()) {
                    while (rs.next()) {
                        InvocationIdentity identity = new InvocationIdentity(
                                rs.getString("tenant_id"),
                                new CapabilityId(rs.getString("capability_id")),
                                new OperationId(rs.getString("operation_id")),
                                rs.getString("idempotency_key"));
                        candidates.add(new RecoveryCandidate(identity,
                                new RequestFingerprint(rs.getString("request_fingerprint")),
                                rs.getString("claim_id"), rs.getLong("fencing_token"),
                                rs.getTimestamp("lease_expires_at").toInstant(),
                                DispatchState.valueOf(rs.getString("state"))));
                    }
                }
            }
            return List.copyOf(candidates);
        });
    }

    @Override
    public RecoveryDecision reconcile(RecoveryCandidate candidate, AuthoritativeOutcome outcome) {
        Objects.requireNonNull(candidate, "candidate");
        Objects.requireNonNull(outcome, "outcome");
        if (outcome.status() == AuthoritativeOutcome.Status.UNKNOWN) {
            return stillCurrent(candidate)
                    ? RecoveryDecision.MANUAL_REVIEW_REQUIRED
                    : RecoveryDecision.STALE_CLAIM;
        }

        CapabilityOperationPort.OperationResult result = outcome.committedResult();
        if (result != null && result.outputJson().getBytes(java.nio.charset.StandardCharsets.UTF_8).length
                > MAX_RESULT_BYTES) {
            throw new IllegalArgumentException("Recovery result exceeds 1 MiB");
        }

        return transaction(connection -> {
            String sql = outcome.status() == AuthoritativeOutcome.Status.COMMITTED
                    ? """
                      UPDATE numou_ai_invocation_lease
                         SET state = 'COMPLETED', result_json = ?, completed_at = clock_timestamp(),
                             updated_at = clock_timestamp(), record_version = record_version + 1
                       WHERE tenant_id = ? AND idempotency_key = ? AND capability_id = ? AND operation_id = ?
                         AND request_fingerprint = ? AND claim_id = ? AND fencing_token = ?
                         AND state = ? AND lease_expires_at <= clock_timestamp()
                      """
                    : """
                      UPDATE numou_ai_invocation_lease
                         SET state = 'CLAIMED_NOT_DISPATCHED', claim_id = ?,
                             fencing_token = fencing_token + 1,
                             lease_expires_at = clock_timestamp() - INTERVAL '1 millisecond',
                             updated_at = clock_timestamp(), record_version = record_version + 1
                       WHERE tenant_id = ? AND idempotency_key = ? AND capability_id = ? AND operation_id = ?
                         AND request_fingerprint = ? AND claim_id = ? AND fencing_token = ?
                         AND state = ? AND lease_expires_at <= clock_timestamp()
                      """;
            try (PreparedStatement update = connection.prepareStatement(sql)) {
                int offset;
                if (result != null) {
                    update.setString(1, result.outputJson());
                    offset = 2;
                } else {
                    update.setString(1, UUID.randomUUID().toString());
                    offset = 2;
                }
                bindCandidate(update, candidate, offset);
                update.setString(offset + 6, candidate.dispatchState().name());
                return update.executeUpdate() == 1
                        ? (result == null ? RecoveryDecision.RETRY_PERMITTED : RecoveryDecision.COMPLETED)
                        : RecoveryDecision.STALE_CLAIM;
            }
        });
    }

    private boolean stillCurrent(RecoveryCandidate candidate) {
        return transaction(connection -> {
            try (PreparedStatement query = connection.prepareStatement("""
                    SELECT 1 FROM numou_ai_invocation_lease
                     WHERE tenant_id = ? AND idempotency_key = ? AND capability_id = ? AND operation_id = ?
                       AND request_fingerprint = ? AND claim_id = ? AND fencing_token = ?
                       AND state = ? AND lease_expires_at <= clock_timestamp()
                    """)) {
                bindCandidate(query, candidate, 1);
                query.setString(8, candidate.dispatchState().name());
                try (ResultSet rs = query.executeQuery()) {
                    return rs.next();
                }
            }
        });
    }

    private static void bindCandidate(PreparedStatement statement, RecoveryCandidate candidate, int start)
            throws SQLException {
        InvocationIdentity identity = candidate.identity();
        statement.setString(start, identity.tenantId());
        statement.setString(start + 1, identity.idempotencyKey());
        statement.setString(start + 2, identity.capabilityId().value());
        statement.setString(start + 3, identity.operationId().value());
        statement.setString(start + 4, candidate.fingerprint().sha256());
        statement.setString(start + 5, candidate.claimId());
        statement.setLong(start + 6, candidate.fencingToken());
    }

    private <T> T transaction(SqlWork<T> work) {
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try {
                T result = work.run(connection);
                connection.commit();
                return result;
            } catch (Exception exception) {
                try { connection.rollback(); } catch (SQLException rollback) { exception.addSuppressed(rollback); }
                if (exception instanceof RuntimeException runtime) throw runtime;
                throw new PostgresLeasedInvocationIdempotencyStore.StoreException(
                        "PostgreSQL invocation recovery failed", exception);
            }
        } catch (SQLException exception) {
            throw new PostgresLeasedInvocationIdempotencyStore.StoreException(
                    "PostgreSQL invocation recovery failed", exception);
        }
    }

    @FunctionalInterface
    private interface SqlWork<T> { T run(Connection connection) throws Exception; }
}
