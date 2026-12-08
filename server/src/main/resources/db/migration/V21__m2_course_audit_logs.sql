-- M2 course metadata audit trail shown on the admin course detail page.
CREATE TABLE m2_course.course_audit_logs (
    id               uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    course_id        uuid NOT NULL,
    actor_account_id uuid NOT NULL,
    action           varchar(32) NOT NULL,
    summary          varchar(200) NOT NULL,
    created_at       timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_course_audit_logs_course_created
    ON m2_course.course_audit_logs (course_id, created_at DESC);

ALTER TABLE m2_course.course_audit_logs
    ADD CONSTRAINT fk_course_audit_logs_course
    FOREIGN KEY (course_id) REFERENCES m2_course.courses (id) ON DELETE CASCADE;
