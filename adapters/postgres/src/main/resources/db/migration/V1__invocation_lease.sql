-- V1: durable tenant-scoped invocation idempotency and fenced leases.
-- Apply with the host's migration runner; this module does not own migrations.

CREATE TABLE IF NOT EXISTS numou_ai_invocation_lease (
    tenant_id             varchar(128) NOT NULL,
    idempotency_key       varchar(256) NOT NULL,
    capability_id         varchar(128) NOT NULL,
    operation_id          varchar(128) NOT NULL,
    request_fingerprint    char(64) NOT NULL CHECK (request_fingerprint ~ '^[a-f0-9]{64}
    claim_id               varchar(128) NOT NULL CHECK (length(trim(claim_id)) BETWEEN 1 AND 128),
    fencing_token          bigint NOT NULL CHECK (fencing_token > 0),
    state                  varchar(32) NOT NULL CHECK (
        state IN ('CLAIMED_NOT_DISPATCHED', 'DISPATCH_STARTED', 'OUTCOME_UNKNOWN', 'COMPLETED')
    ),
    lease_expires_at       timestamptz NOT NULL,
    result_json            text,
    created_at             timestamptz NOT NULL DEFAULT clock_timestamp(),
    updated_at             timestamptz NOT NULL DEFAULT clock_timestamp(),
    completed_at           timestamptz,
    record_version         bigint NOT NULL DEFAULT 1 CHECK (record_version > 0),
    PRIMARY KEY (tenant_id, idempotency_key),
    CHECK (
        (state = 'COMPLETED' AND result_json IS NOT NULL AND completed_at IS NOT NULL)
        OR
        (state <> 'COMPLETED' AND result_json IS NULL AND completed_at IS NULL)
    ),
    CHECK (result_json IS NULL OR octet_length(result_json) <= 1048576)
);

CREATE INDEX IF NOT EXISTS idx_numou_ai_invocation_lease_expiry
    ON numou_ai_invocation_lease (lease_expires_at)
    WHERE state <> 'COMPLETED';

CREATE INDEX IF NOT EXISTS idx_numou_ai_invocation_lease_recovery
    ON numou_ai_invocation_lease (state, lease_expires_at)
    WHERE state IN ('DISPATCH_STARTED', 'OUTCOME_UNKNOWN');
),
    claim_id               varchar(128) NOT NULL,
    fencing_token          bigint NOT NULL CHECK (fencing_token > 0),
    state                  varchar(32) NOT NULL CHECK (
        state IN ('CLAIMED_NOT_DISPATCHED', 'DISPATCH_STARTED', 'OUTCOME_UNKNOWN', 'COMPLETED')
    ),
    lease_expires_at       timestamptz NOT NULL,
    result_json            text,
    created_at             timestamptz NOT NULL DEFAULT clock_timestamp(),
    updated_at             timestamptz NOT NULL DEFAULT clock_timestamp(),
    completed_at           timestamptz,
    record_version         bigint NOT NULL DEFAULT 1 CHECK (record_version > 0),
    PRIMARY KEY (tenant_id, idempotency_key),
    CHECK (
        (state = 'COMPLETED' AND result_json IS NOT NULL AND completed_at IS NOT NULL)
        OR
        (state <> 'COMPLETED' AND result_json IS NULL AND completed_at IS NULL)
    ),
    CHECK (result_json IS NULL OR octet_length(result_json) <= 1048576)
);

CREATE INDEX IF NOT EXISTS idx_numou_ai_invocation_lease_expiry
    ON numou_ai_invocation_lease (lease_expires_at)
    WHERE state <> 'COMPLETED';

CREATE INDEX IF NOT EXISTS idx_numou_ai_invocation_lease_recovery
    ON numou_ai_invocation_lease (state, lease_expires_at)
    WHERE state IN ('DISPATCH_STARTED', 'OUTCOME_UNKNOWN');
