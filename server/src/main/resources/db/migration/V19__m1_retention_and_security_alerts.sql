-- V19: M1 定时运维基础设施（改进建议 §4 方案 A + 方案 B）。
--
-- 方案 A：把 M1 审计对象纳入 ops.cleanup_jobs 的类型枚举，供清理任务登记。
-- 方案 B：安全告警落库，按 (account_id, alert_type, window_start) 幂等，
--         避免同一窗口重复发信；email_sent 记录通知是否已送达。

ALTER TABLE ops.cleanup_jobs DROP CONSTRAINT ck_cleanup_jobs_type;
ALTER TABLE ops.cleanup_jobs ADD CONSTRAINT ck_cleanup_jobs_type
    CHECK (root_type IN ('submission', 'training_record', 'temp_attempt', 'material',
                         'login_event', 'email_code'));

CREATE TABLE IF NOT EXISTS m1_auth.security_alerts (
    id           uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    account_id   uuid NOT NULL REFERENCES m1_auth.accounts(id),
    alert_type   varchar(32) NOT NULL,
    method       varchar(16),
    ip           inet,
    detail       text,
    window_start timestamptz NOT NULL,
    email_sent   boolean NOT NULL DEFAULT false,
    created_at   timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT ck_security_alert_type CHECK (
        alert_type IN ('repeated_failure', 'multi_ip_success')),
    CONSTRAINT uq_security_alert_window
        UNIQUE (account_id, alert_type, window_start)
);

CREATE INDEX IF NOT EXISTS idx_security_alerts_created
    ON m1_auth.security_alerts(created_at);
