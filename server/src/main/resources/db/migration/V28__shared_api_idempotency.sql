-- V28: REST API Idempotency-Key 存储（02 §8.4）
--
-- 创建 / 提交类接口携带 Idempotency-Key 时，服务端按 (scope, key) 预留并缓存
-- 2xx 响应 24 小时；重复请求返回缓存结果，相同 key 不同请求返回 409。
-- scope = 认证账号 ID（公开接口为 anonymous）；记录过期或 in_progress 超时后
-- 允许重新占用，避免进程崩溃后永久占用 key。
CREATE TABLE ops.idempotency_records (
    id                    uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    scope                 varchar(128) NOT NULL,
    idempotency_key       varchar(128) NOT NULL,
    request_method        varchar(16) NOT NULL,
    request_path          text NOT NULL,
    request_hash          varchar(64) NOT NULL,
    status                varchar(16) NOT NULL DEFAULT 'in_progress',
    response_status       integer,
    response_content_type varchar(255),
    response_body         text,
    created_at            timestamptz NOT NULL DEFAULT now(),
    completed_at          timestamptz,
    expires_at            timestamptz NOT NULL,
    CONSTRAINT uq_idempotency_scope_key UNIQUE (scope, idempotency_key),
    CONSTRAINT ck_idempotency_status CHECK (status IN ('in_progress', 'completed'))
);

CREATE INDEX idx_idempotency_expires_at ON ops.idempotency_records (expires_at);
