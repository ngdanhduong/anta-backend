CREATE TABLE IF NOT EXISTS payment_intents (
    id VARCHAR(64) PRIMARY KEY,
    booking_id VARCHAR(64) NOT NULL,
    user_id VARCHAR(64) NOT NULL,
    amount BIGINT NOT NULL,
    status VARCHAR(32) NOT NULL,
    refund_status VARCHAR(32),
    updated_at_ms BIGINT NOT NULL
);

CREATE TABLE IF NOT EXISTS refunds (
    id VARCHAR(64) PRIMARY KEY,
    order_code VARCHAR(64) NOT NULL,
    provider VARCHAR(32) NOT NULL,
    amount BIGINT NOT NULL,
    percent INT NOT NULL,
    reason TEXT NOT NULL,
    status VARCHAR(32) NOT NULL,
    provider_ref VARCHAR(128),
    created_at_ms BIGINT NOT NULL
);
