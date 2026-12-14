-- M10 深分页 demo 数据清理：按批次删除 code 前缀为 DEMO-DEEP- 的合成课程。
--
-- 用法（psql 变量）：
--   \set batch_size 50000
--   \i scripts/sql/m10_clean_deep_courses.sql
--
-- 只删除合成课程，不触碰真实课程；批次提交避免一个超长事务撑大 WAL。

\set ON_ERROR_STOP on

CREATE OR REPLACE PROCEDURE m10_clean_deep_courses(
    batch_size integer DEFAULT 50000
)
LANGUAGE plpgsql
AS $$
DECLARE
    deleted integer;
    total_deleted integer := 0;
BEGIN
    IF batch_size IS NULL OR batch_size <= 0 THEN
        RAISE EXCEPTION 'batch_size must be positive';
    END IF;

    LOOP
        DELETE FROM m2_course.courses
         WHERE id IN (
             SELECT id
               FROM m2_course.courses
              WHERE code LIKE 'DEMO-DEEP-%'
              LIMIT batch_size
         );
        GET DIAGNOSTICS deleted = ROW_COUNT;
        COMMIT;
        EXIT WHEN deleted = 0;
        total_deleted := total_deleted + deleted;
        RAISE NOTICE 'M10 deep courses cleanup: % deleted', total_deleted;
    END LOOP;

    ANALYZE m2_course.courses;
END;
$$;

CALL m10_clean_deep_courses(:batch_size);
