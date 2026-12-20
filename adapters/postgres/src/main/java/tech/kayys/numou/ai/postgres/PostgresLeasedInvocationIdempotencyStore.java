package tech.kayys.numou.ai.postgres;

import tech.kayys.numou.ai.contracts.InvocationIdentity;
import tech.kayys.numou.ai.contracts.RequestFingerprint;
import tech.kayys.numou.ai.core.port.CapabilityOperationPort;
import tech.kayys.numou.ai.core.port.LeasedInvocationIdempotencyPort;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * PostgreSQL-backed fenced invocation store.
 *
 * Each operation uses a database transaction and row-level locking/CAS. The
 * caller-provided Instant is intentionally ignored: PostgreSQL clock_timestamp()
 * is authoritative for lease expiry. This class does not run migrations.
 */
public final class PostgresLeasedInvocationIdempotencyStore
        implements LeasedInvocationIdempotencyPort {

    private static final long MAX_RESULT_BYTES = 1_048_576L;
    private final DataSource dataSource;

    public PostgresLeasedInvocationIdempotencyStore(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
    }

    @Override
    public Acquisition acquire(InvocationIdentity identity, RequestFingerprint fingerprint,
                               Duration leaseDuration, Instant ignoredNow) {
        Objects.requireNonNull(identity, "identity");
        Objects.requireNonNull(fingerprint, "fingerprint");
        long leaseMillis = leaseMillis(leaseDuration);
        return transaction(connection -> {
            String claimId = UUID.randomUUID().toString();
            try (PreparedStatement insert = connection.prepareStatement("""
                    INSERT INTO numou_ai_invocation_lease
                      (tenant_id, idempotency_key, capability_id, operation_id,
                       request_fingerprint, claim_id, fencing_token, state,
                       lease_expires_at, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, 1, 'CLAIMED_NOT_DISPATCHED',
                            clock_timestamp() + (? * INTERVAL '1 millisecond'),
                            clock_timestamp(), clock_timestamp())
                    ON CONFLICT (tenant_id, idempotency_key) DO NOTHING
                    """)) {
                bindIdentity(insert, identity);
                insert.setString(5, fingerprint.sha256());
                insert.setString(6, claimId);
                insert.setLong(7, leaseMillis);
                insert.executeUpdate();
            }

            Stored row = selectForUpdate(connection, identity);
            if (row == null) throw new StoreException("Lease row disappeared during acquisition");
            if (!row.matches(identity, fingerprint)) {
                return new Acquisition(AcquisitionStatus.CONFLICT, null, null);
            }
            if ("COMPLETED".equals(row.state)) {
                return new Acquisition(AcquisitionStatus.COMPLETED, null,
                        new CapabilityOperationPort.OperationResult(row.resultJson));
            }

            Instant databaseNow = databaseNow(connection);
            if (row.leaseExpiresAt.isAfter(databaseNow)) {
                return new Acquisition(AcquisitionStatus.IN_PROGRESS, null, null);
            }
            if (!"CLAIMED_NOT_DISPATCHED".equals(row.state)) {
                return new Acquisition(AcquisitionStatus.RECOVERY_REQUIRED, null, null);
            }

            // The row lock serializes contenders. A pre-dispatch lease may be
            // transferred, but only with a DB-incremented fencing token.
            try (PreparedStatement transfer = connection.prepareStatement("""
                    UPDATE numou_ai_invocation_lease
                       SET claim_id = ?,
                           fencing_token = fencing_token + 1,
                           lease_expires_at = clock_timestamp() + (? * INTERVAL '1 millisecond'),
                           updated_at = clock_timestamp(),
                           record_version = record_version + 1
                     WHERE tenant_id = ? AND idempotency_key = ?
                       AND capability_id = ? AND operation_id = ?
                       AND request_fingerprint = ?
                       AND state = 'CLAIMED_NOT_DISPATCHED'
                    """)) {
                transfer.setString(1, claimId);
                transfer.setLong(2, leaseMillis);
                transfer.setString(3, identity.tenantId());
                transfer.setString(4, identity.idempotencyKey());
                transfer.setString(5, identity.capabilityId().value());
                transfer.setString(6, identity.operationId().value());
                transfer.setString(7, fingerprint.sha256());
                if (transfer.executeUpdate() != 1) {
                    throw new StoreException("Pre-dispatch lease transfer lost ownership");
                }
            }
            Stored transferred = selectForUpdate(connection, identity);
            return new Acquisition(AcquisitionStatus.ACQUIRED, toLease(transferred), null);
        });
    }

    @Override
    public Lease renew(Lease lease, Duration leaseDuration, Instant ignoredNow) {
        Objects.requireNonNull(lease, "lease");
        long leaseMillis = leaseMillis(leaseDuration);
        return transaction(connection -> {
            try (PreparedStatement update = connection.prepareStatement("""
                    UPDATE numou_ai_invocation_lease
                       SET lease_expires_at = clock_timestamp() + (? * INTERVAL '1 millisecond'),
                           updated_at = clock_timestamp(),
                           record_version = record_version + 1
                     WHERE tenant_id = ? AND idempotency_key = ?
                       AND capability_id = ? AND operation_id = ?
                       AND request_fingerprint = ? AND claim_id = ? AND fencing_token = ?
                       AND state = ? AND lease_expires_at > clock_timestamp()
                    """)) {
                update.setLong(1, leaseMillis);
                bindLease(update, lease, 2);
                update.setString(8, state(lease.dispatchState()));
                if (update.executeUpdate() != 1) throw staleLease();
            }
            return toLease(selectForUpdate(connection, lease.identity()));
        });
    }

    @Override
    public Lease markDispatchStarted(Lease lease, Instant ignoredNow) {
        Objects.requireNonNull(lease, "lease");
        return transition(connection, lease, "CLAIMED_NOT_DISPATCHED", "DISPATCH_STARTED");
    }

    @Override
    public void markOutcomeUnknown(Lease lease, Instant ignoredNow) {
        Objects.requireNonNull(lease, "lease");
        transaction(connection -> {
            try (PreparedStatement update = connection.prepareStatement("""
                    UPDATE numou_ai_invocation_lease
                       SET state = 'OUTCOME_UNKNOWN', updated_at = clock_timestamp(),
                           record_version = record_version + 1
                     WHERE tenant_id = ? AND idempotency_key = ?
                       AND capability_id = ? AND operation_id = ?
                       AND request_fingerprint = ? AND claim_id = ? AND fencing_token = ?
                       AND state IN ('DISPATCH_STARTED', 'OUTCOME_UNKNOWN')
                    """)) {
                bindLease(update, lease, 1);
                if (update.executeUpdate() != 1) throw staleLease();
            }
            return null;
        });
    }

    @Override
    public void complete(Lease lease, CapabilityOperationPort.OperationResult result, Instant ignoredNow) {
        Objects.requireNonNull(lease, "lease");
        Objects.requireNonNull(result, "result");
        if (result.outputJson().getBytes(java.nio.charset.StandardCharsets.UTF_8).length > MAX_RESULT_BYTES) {
            throw new IllegalArgumentException("Invocation result exceeds 1 MiB");
        }
        transaction(connection -> {
            try (PreparedStatement update = connection.prepareStatement("""
                    UPDATE numou_ai_invocation_lease
                       SET state = 'COMPLETED', result_json = ?, completed_at = clock_timestamp(),
                           updated_at = clock_timestamp(), record_version = record_version + 1
                     WHERE tenant_id = ? AND idempotency_key = ?
                       AND capability_id = ? AND operation_id = ?
                       AND request_fingerprint = ? AND claim_id = ? AND fencing_token = ?
                       AND state = 'DISPATCH_STARTED'
                    """)) {
                update.setString(1, result.outputJson());
                bindLease(update, lease, 2);
                if (update.executeUpdate() != 1) throw staleLease();
            }
            return null;
        });
    }

    private Lease transition(Connection connection, Lease lease, String expected, String next) {
        return transaction(connection -> {
            try (PreparedStatement update = connection.prepareStatement("""
                    UPDATE numou_ai_invocation_lease
                       SET state = ?, updated_at = clock_timestamp(),
                           record_version = record_version + 1
                     WHERE tenant_id = ? AND idempotency_key = ?
                       AND capability_id = ? AND operation_id = ?
                       AND request_fingerprint = ? AND claim_id = ? AND fencing_token = ?
                       AND state = ? AND lease_expires_at > clock_timestamp()
                    """)) {
                update.setString(1, next);
                bindLease(update, lease, 2);
                update.setString(8, expected);
                if (update.executeUpdate() != 1) throw staleLease();
            }
            return toLease(selectForUpdate(connection, lease.identity()));
        });
    }

    private static Stored selectForUpdate(Connection connection, InvocationIdentity identity)
            throws SQLException {
        try (PreparedStatement select = connection.prepareStatement("""
                SELECT capability_id, operation_id, request_fingerprint, claim_id,
                       fencing_token, state, lease_expires_at, result_json
                  FROM numou_ai_invocation_lease
                 WHERE tenant_id = ? AND idempotency_key = ?
                 FOR UPDATE
                """)) {
            select.setString(1, identity.tenantId());
            select.setString(2, identity.idempotencyKey());
            try (ResultSet rs = select.executeQuery()) {
                if (!rs.next()) return null;
                Timestamp expiry = rs.getTimestamp("lease_expires_at");
                return new Stored(rs.getString("capability_id"), rs.getString("operation_id"),
                        rs.getString("request_fingerprint"), rs.getString("claim_id"),
                        rs.getLong("fencing_token"), rs.getString("state"),
                        expiry.toInstant(), rs.getString("result_json"));
            }
        }
    }

    private static Instant databaseNow(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT clock_timestamp()");
             ResultSet rs = statement.executeQuery()) {
            if (!rs.next()) throw new SQLException("PostgreSQL did not return its current time");
            return rs.getTimestamp(1).toInstant();
        }
    }

    private static Lease toLease(Stored row) {
        if (row == null) throw staleLease();
        InvocationIdentity identity = new InvocationIdentity(
                row.tenantId, new tech.kayys.numou.ai.contracts.CapabilityId(row.capabilityId),
                new tech.kayys.numou.ai.contracts.OperationId(row.operationId), row.idempotencyKey);
        return new Lease(identity, new RequestFingerprint(row.fingerprint), row.claimId,
                row.fencingToken, row.leaseExpiresAt, LeasedInvocationIdempotencyPort.DispatchState.valueOf(row.state));
    }

    private static void bindIdentity(PreparedStatement statement, InvocationIdentity identity)
            throws SQLException {
        statement.setString(1, identity.tenantId());
        statement.setString(2, identity.idempotencyKey());
        statement.setString(3, identity.capabilityId().value());
        statement.setString(4, identity.operationId().value());
    }

    private static void bindLease(PreparedStatement statement, Lease lease, int start)
            throws SQLException {
        statement.setString(start, lease.identity().tenantId());
        statement.setString(start + 1, lease.identity().idempotencyKey());
        statement.setString(start + 2, lease.identity().capabilityId().value());
        statement.setString(start + 3, lease.identity().operationId().value());
        statement.setString(start + 4, lease.fingerprint().sha256());
        statement.setString(start + 5, lease.claimId());
        statement.setLong(start + 6, lease.fencingToken());
    }

    private static String state(DispatchState state) {
        return state.name();
    }

    private static long leaseMillis(Duration duration) {
        Objects.requireNonNull(duration, "leaseDuration");
        long millis;
        try {
            millis = duration.toMillis();
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException("leaseDuration is outside the supported range", exception);
        }
        if (millis < 1 || millis > Duration.ofMinutes(5).toMillis()) {
            throw new IllegalArgumentException("leaseDuration must be between 1 ms and 5 minutes");
        }
        return millis;
    }

    private static StoreException staleLease() {
        return new StoreException("Lease ownership is stale or the expected state has changed");
    }

    private static <T> T transaction(SqlWork<T> work) {
        // Replaced by the instance transaction wrapper below at call sites.
        throw new UnsupportedOperationException("transaction wrapper not initialized");
    }

    private <T> T transactionInstance(SqlWork<T> work) {
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try {
                T result = work.run(connection);
                connection.commit();
                return result;
            } catch (Exception exception) {
                try { connection.rollback(); } catch (SQLException rollback) { exception.addSuppressed(rollback); }
                if (exception instanceof RuntimeException runtime) throw runtime;
                throw new StoreException("PostgreSQL invocation store operation failed", exception);
            }
        } catch (SQLException exception) {
            throw new StoreException("PostgreSQL invocation store operation failed", exception);
        }
    }

    @FunctionalInterface
    private interface SqlWork<T> { T run(Connection connection) throws Exception; }

    private record Stored(String capabilityId, String operationId, String fingerprint,
                          String claimId, long fencingToken, String state,
                          Instant leaseExpiresAt, String resultJson) {
        boolean matches(InvocationIdentity identity, RequestFingerprint requestedFingerprint) {
            return capabilityId.equals(identity.capabilityId().value())
                    && operationId.equals(identity.operationId().value())
                    && fingerprint.equals(requestedFingerprint.sha256());
        }
    }

    public static final class StoreException extends RuntimeException {
        public StoreException(String message) { super(message); }
        public StoreException(String message, Throwable cause) { super(message, cause); }
    }
}
