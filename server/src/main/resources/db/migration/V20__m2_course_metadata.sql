-- M2 course metadata: optional course code and description shown on the course create page.
-- Code is unique per school when present; legacy rows keep NULL.
ALTER TABLE m2_course.courses
    ADD COLUMN code varchar(50);

ALTER TABLE m2_course.courses
    ADD COLUMN description varchar(500);

CREATE UNIQUE INDEX uq_courses_school_code
    ON m2_course.courses (school_id, code)
    WHERE code IS NOT NULL;
