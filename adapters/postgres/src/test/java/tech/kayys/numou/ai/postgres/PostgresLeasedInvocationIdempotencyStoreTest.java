package tech.kayys.numou.ai.postgres;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tech.kayys.numou.ai.contracts.CapabilityId;
import tech.kayys.numou.ai.contracts.InvocationIdentity;
import tech.kayys.numou.ai.contracts.OperationId;
import tech.kayys.numou.ai.contracts.RequestFingerprint;
import tech.kayys.numou.ai.core.port.CapabilityOperationPort;
import tech.kayys.numou.ai.core.port.LeasedInvocationIdempotencyPort;
import tech.kayys.numou.ai.core.port.InvocationRecoveryPort;

import org.postgresql.ds.PGSimpleDataSource;
import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@Testcontainers(disabledWithoutDocker = true)
class PostgresLeasedInvocationIdempotencyStoreTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>("postgres:16-alpine");

    private static DataSource dataSource;
    private static PostgresLeasedInvocationIdempotencyStore store;
    private static PostgresInvocationRecoveryStore recovery;

    @BeforeAll
    static void initializeDatabase() throws Exception {
        PGSimpleDataSource source = new PGSimpleDataSource();
        source.setURL(POSTGRES.getJdbcUrl());
        source.setUser(POSTGRES.getUsername());
        source.setPassword(POSTGRES.getPassword());
        dataSource = source;
        store = new PostgresLeasedInvocationIdempotencyStore(dataSource);
        recovery = new PostgresInvocationRecoveryStore(dataSource);
        String migration;
        try (var input = PostgresLeasedInvocationIdempotencyStoreTest.class
                .getResourceAsStream("/db/migration/V1__invocation_lease.sql")) {
            assertNotNull(input, "V1 migration must be on the test classpath");
            migration = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        migration = migration.replaceAll("(?m)^\\s*--.*$", "");
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            for (String sql : migration.split(";")) {
                if (!sql.isBlank()) statement.execute(sql);
            }
        }
    }

    @AfterEach
    void clearRows() throws Exception {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("TRUNCATE TABLE numou_ai_invocation_lease");
        }
    }

    @Test
    void concurrentSameTenantKeyHasExactlyOneOwner() throws Exception {
        int contenders = 12;
        var barrier = new CyclicBarrier(contenders);
        var executor = Executors.newFixedThreadPool(contenders);
        try {
            List<java.util.concurrent.Future<LeasedInvocationIdempotencyPort.Acquisition>> futures =
                    new ArrayList<>();
            for (int i = 0; i < contenders; i++) {
                futures.add(executor.submit(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    return store.acquire(identity("tenant-a", "shared-key", "post"),
                            fingerprint("same-request"), Duration.ofSeconds(30), Instant.EPOCH);
                }));
            }
            long owners = 0;
            long inProgress = 0;
            for (var future : futures) {
                var result = future.get(20, TimeUnit.SECONDS);
                if (result.status() == LeasedInvocationIdempotencyPort.AcquisitionStatus.ACQUIRED) owners++;
                if (result.status() == LeasedInvocationIdempotencyPort.AcquisitionStatus.IN_PROGRESS) inProgress++;
            }
            assertEquals(1, owners);
            assertEquals(contenders - 1, inProgress);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void tenantKeyBindingConflictsAcrossOperationsButIsolatedAcrossTenants() {
        var first = store.acquire(identity("tenant-a", "same-key", "post"),
                fingerprint("body"), Duration.ofSeconds(30), Instant.now());
        assertEquals(LeasedInvocationIdempotencyPort.AcquisitionStatus.ACQUIRED, first.status());

        var changedOperation = store.acquire(identity("tenant-a", "same-key", "refund"),
                fingerprint("body"), Duration.ofSeconds(30), Instant.now());
        assertEquals(LeasedInvocationIdempotencyPort.AcquisitionStatus.CONFLICT, changedOperation.status());

        var changedPayload = store.acquire(identity("tenant-a", "same-key", "post"),
                fingerprint("different-body"), Duration.ofSeconds(30), Instant.now());
        assertEquals(LeasedInvocationIdempotencyPort.AcquisitionStatus.CONFLICT, changedPayload.status());

        var otherTenant = store.acquire(identity("tenant-b", "same-key", "post"),
                fingerprint("body"), Duration.ofSeconds(30), Instant.now());
        assertEquals(LeasedInvocationIdempotencyPort.AcquisitionStatus.ACQUIRED, otherTenant.status());
    }

    @Test
    void completedResultReplaysWithoutChangingItsRepresentation() {
        var identity = identity("tenant-a", "replay-key", "post");
        var acquired = store.acquire(identity, fingerprint("body"), Duration.ofSeconds(30), Instant.now());
        var dispatch = store.markDispatchStarted(acquired.lease(), Instant.now());
        String output = "{ \"posted\" : true, \"sequence\" : 7 }";
        store.complete(dispatch, new CapabilityOperationPort.OperationResult(output), Instant.now());

        var replay = store.acquire(identity, fingerprint("body"), Duration.ofSeconds(30), Instant.now());
        assertEquals(LeasedInvocationIdempotencyPort.AcquisitionStatus.COMPLETED, replay.status());
        assertEquals(output, replay.replayResult().outputJson());
    }

    @Test
    void expiredPreDispatchLeaseTransfersWithHigherFenceAndRejectsStaleOwner() throws Exception {
        var identity = identity("tenant-a", "fence-key", "post");
        var first = store.acquire(identity, fingerprint("body"), Duration.ofMillis(25), Instant.now());
        Thread.sleep(100);
        var second = store.acquire(identity, fingerprint("body"), Duration.ofSeconds(30), Instant.now());

        assertEquals(LeasedInvocationIdempotencyPort.AcquisitionStatus.ACQUIRED, second.status());
        assertTrue(second.lease().fencingToken() > first.lease().fencingToken());
        assertThrows(PostgresLeasedInvocationIdempotencyStore.StoreException.class,
                () -> store.markDispatchStarted(first.lease(), Instant.now()));
        var currentOwner = store.markDispatchStarted(second.lease(), Instant.now());
        assertEquals(LeasedInvocationIdempotencyPort.DispatchState.DISPATCH_STARTED,
                currentOwner.dispatchState());
        assertThrows(PostgresLeasedInvocationIdempotencyStore.StoreException.class,
                () -> store.complete(first.lease(),
                        new CapabilityOperationPort.OperationResult("{\"stale\":true}"), Instant.now()));
        assertThrows(PostgresLeasedInvocationIdempotencyStore.StoreException.class,
                () -> store.markOutcomeUnknown(first.lease(), Instant.now()));
    }

    @Test
    void expiredPostDispatchLeaseRequiresRecoveryAndNeverReacquires() throws Exception {
        var identity = identity("tenant-a", "unknown-key", "post");
        var first = store.acquire(identity, fingerprint("body"), Duration.ofMillis(25), Instant.now());
        store.markDispatchStarted(first.lease(), Instant.now());
        Thread.sleep(100);

        var retry = store.acquire(identity, fingerprint("body"), Duration.ofSeconds(30), Instant.now());
        assertEquals(LeasedInvocationIdempotencyPort.AcquisitionStatus.RECOVERY_REQUIRED, retry.status());
    }

    @Test
    void databaseClockControlsExpiryInsteadOfCallerClock() {
        var acquired = store.acquire(identity("tenant-a", "clock-key", "post"),
                fingerprint("body"), Duration.ofSeconds(30), Instant.parse("1900-01-01T00:00:00Z"));
        assertEquals(LeasedInvocationIdempotencyPort.AcquisitionStatus.ACQUIRED, acquired.status());
    }


    @Test
    void committedRecoveryCompletesAndReplaysExactResult() throws Exception {
        var identity = identity("tenant-a", "recover-commit", "post");
        var lease = store.acquire(identity, fingerprint("body"), Duration.ofMillis(500), Instant.now()).lease();
        store.markDispatchStarted(lease, Instant.now());
        Thread.sleep(650);
        var candidates = recovery.findExpiredClaims(Instant.EPOCH, 10);
        assertEquals(1, candidates.size());
        String output = "{ \"committed\" : true }";
        var decision = recovery.reconcile(candidates.get(0),
                InvocationRecoveryPort.AuthoritativeOutcome.committed(
                        new CapabilityOperationPort.OperationResult(output)));
        assertEquals(InvocationRecoveryPort.RecoveryDecision.COMPLETED, decision);
        var replay = store.acquire(identity, fingerprint("body"), Duration.ofSeconds(10), Instant.now());
        assertEquals(LeasedInvocationIdempotencyPort.AcquisitionStatus.COMPLETED, replay.status());
        assertEquals(output, replay.replayResult().outputJson());
    }

    @Test
    void notCommittedRecoveryAdvancesFenceBeforeRetryCanAcquire() throws Exception {
        var identity = identity("tenant-a", "recover-retry", "post");
        var lease = store.acquire(identity, fingerprint("body"), Duration.ofMillis(500), Instant.now()).lease();
        var dispatched = store.markDispatchStarted(lease, Instant.now());
        Thread.sleep(650);
        var candidate = recovery.findExpiredClaims(Instant.EPOCH, 10).get(0);
        assertEquals(lease.fencingToken(), candidate.fencingToken());
        var decision = recovery.reconcile(candidate, InvocationRecoveryPort.AuthoritativeOutcome.notCommitted());
        assertEquals(InvocationRecoveryPort.RecoveryDecision.RETRY_PERMITTED, decision);
        assertEquals(LeasedInvocationIdempotencyPort.AcquisitionStatus.ACQUIRED,
                store.acquire(identity, fingerprint("body"), Duration.ofSeconds(10), Instant.now()).status());
        assertThrows(PostgresLeasedInvocationIdempotencyStore.StoreException.class,
                () -> store.markOutcomeUnknown(dispatched, Instant.now()));
    }

    @Test
    void unknownOutcomeRemainsUnresolvedAndStaleCandidatesCannotReconcile() throws Exception {
        var identity = identity("tenant-a", "recover-unknown", "post");
        var lease = store.acquire(identity, fingerprint("body"), Duration.ofMillis(500), Instant.now()).lease();
        store.markDispatchStarted(lease, Instant.now());
        Thread.sleep(650);
        var candidate = recovery.findExpiredClaims(Instant.EPOCH, 10).get(0);
        assertEquals(InvocationRecoveryPort.RecoveryDecision.MANUAL_REVIEW_REQUIRED,
                recovery.reconcile(candidate, InvocationRecoveryPort.AuthoritativeOutcome.unknown()));
        assertEquals(InvocationRecoveryPort.RecoveryDecision.RETRY_PERMITTED,
                recovery.reconcile(candidate, InvocationRecoveryPort.AuthoritativeOutcome.notCommitted()));
        assertEquals(InvocationRecoveryPort.RecoveryDecision.STALE_CLAIM,
                recovery.reconcile(candidate, InvocationRecoveryPort.AuthoritativeOutcome.notCommitted()));
    }

    @Test
    void concurrentRecoveryWorkersCannotApplySameCandidateTwice() throws Exception {
        var identity = identity("tenant-a", "recover-race", "post");
        var lease = store.acquire(identity, fingerprint("body"), Duration.ofMillis(500), Instant.now()).lease();
        store.markDispatchStarted(lease, Instant.now());
        Thread.sleep(650);
        var candidate = recovery.findExpiredClaims(Instant.EPOCH, 10).get(0);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var barrier = new CyclicBarrier(2);
            var first = executor.submit(() -> {
                barrier.await();
                return recovery.reconcile(candidate, InvocationRecoveryPort.AuthoritativeOutcome.notCommitted());
            });
            var second = executor.submit(() -> {
                barrier.await();
                return recovery.reconcile(candidate, InvocationRecoveryPort.AuthoritativeOutcome.notCommitted());
            });
            var decisions = List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
            assertEquals(1, decisions.stream().filter(d -> d == InvocationRecoveryPort.RecoveryDecision.RETRY_PERMITTED).count());
            assertEquals(1, decisions.stream().filter(d -> d == InvocationRecoveryPort.RecoveryDecision.STALE_CLAIM).count());
        } finally {
            executor.shutdownNow();
        }
    }

    private static InvocationIdentity identity(String tenant, String key, String operation) {
        return new InvocationIdentity(tenant, new CapabilityId("finance"),
                new OperationId(operation), key);
    }

    private static RequestFingerprint fingerprint(String value) {
        return RequestFingerprint.fromCanonicalEnvelope(value.getBytes(StandardCharsets.UTF_8));
    }
}
