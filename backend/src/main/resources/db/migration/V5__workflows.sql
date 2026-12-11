-- The workflow engine's memory. A run is also its own queue entry: it is "due" when next_run_at has passed
-- and no worker holds an unexpired lease on it. A worker that dies simply stops renewing, so its lease runs
-- out and another worker takes the run over.
CREATE TABLE workflow_runs (
    id           UUID         PRIMARY KEY,
    workflow     VARCHAR(60)  NOT NULL,
    subject      VARCHAR(100) NOT NULL,
    status       VARCHAR(10)  NOT NULL DEFAULT 'RUNNING'
                              CHECK (status IN ('RUNNING', 'SUCCEEDED', 'FAILED')),
    current_step INT          NOT NULL DEFAULT 0,
    attempt      INT          NOT NULL DEFAULT 0,
    next_run_at  TIMESTAMPTZ  NOT NULL,
    lease_token  UUID,
    lease_until  TIMESTAMPTZ,
    error        TEXT,
    created_at   TIMESTAMPTZ  NOT NULL,
    updated_at   TIMESTAMPTZ  NOT NULL,
    -- one run per workflow and subject: starting twice cannot process a video twice
    UNIQUE (workflow, subject)
);
CREATE INDEX workflow_runs_due_idx ON workflow_runs (next_run_at) WHERE status = 'RUNNING';
CREATE INDEX workflow_runs_recent_idx ON workflow_runs (created_at DESC, id DESC);

-- The history: one row per try of a step.
CREATE TABLE workflow_attempts (
    id          BIGSERIAL    PRIMARY KEY,
    run_id      UUID         NOT NULL REFERENCES workflow_runs (id) ON DELETE CASCADE,
    step_index  INT          NOT NULL,
    step_name   VARCHAR(60)  NOT NULL,
    attempt     INT          NOT NULL,
    started_at  TIMESTAMPTZ  NOT NULL,
    finished_at TIMESTAMPTZ,
    outcome     VARCHAR(10)  CHECK (outcome IN ('SUCCEEDED', 'FAILED', 'ABANDONED')),
    error       TEXT,
    output      TEXT
);
CREATE INDEX workflow_attempts_run_idx ON workflow_attempts (run_id, id);
