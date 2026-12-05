-- Service status set by Bynex Labs through signed commands (company backend contract, Part 4.2;
-- owner decisions 2026-12-05). While SUSPENDED the API refuses every request and background jobs
-- pause. Kept in the database so a suspension survives restarts.
CREATE TABLE service_status (
    id                SMALLINT     PRIMARY KEY,
    status            VARCHAR(20)  NOT NULL,
    reason            VARCHAR(500),
    company_reference VARCHAR(255),
    last_command_id   VARCHAR(255),
    changed_at        TIMESTAMPTZ  NOT NULL,
    CONSTRAINT service_status_single_row CHECK (id = 1),
    CONSTRAINT service_status_known_status CHECK (status IN ('ACTIVE', 'SUSPENDED'))
);

INSERT INTO service_status (id, status, changed_at) VALUES (1, 'ACTIVE', NOW());

-- Command IDs (jti) already applied, kept until the command expires, so a captured command can't
-- be sent again while it's still valid.
CREATE TABLE used_service_status_command (
    command_id VARCHAR(255) PRIMARY KEY,
    expires_at TIMESTAMPTZ  NOT NULL
);

CREATE INDEX used_service_status_command_expires_at ON used_service_status_command (expires_at);
