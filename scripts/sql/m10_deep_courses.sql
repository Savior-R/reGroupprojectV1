-- M10 深分页演示数据：批量生成合成课程。
--
-- 只用于 demo / 压测，不属于正式迁移；由 scripts/seed-deep-search.sh 或
-- docker compose --profile deep-search run --rm deep-search-seed 调用。
--
-- 用法（psql 变量）：
--   \set count 10000000
--   \set batch_size 100000
--   \i scripts/sql/m10_deep_courses.sql
--
-- 生成规则：
--   - id / 名称 / 编码由序号确定性生成，重复执行不会重复插入；
--   - 名称统一包含「深分页演示课程」，方便用同一个关键词检索到 1000 万条；
--   - 批次提交，避免一个超长事务撑爆 WAL / undo；
--   - 不生成 course_teachers / course_majors，控制 demo 体积；学生搜索只依赖
--     school_id + status，教师搜索这 1000 万条合成课程不会命中。

\set ON_ERROR_STOP on

CREATE OR REPLACE PROCEDURE m10_seed_deep_courses(
    total_rows integer,
    batch_size integer DEFAULT 100000
)
LANGUAGE plpgsql
AS $$
DECLARE
    start_n integer := 1;
    end_n integer;
    inserted integer;
BEGIN
    IF total_rows IS NULL OR total_rows <= 0 THEN
        RAISE EXCEPTION 'total_rows must be positive';
    END IF;
    IF batch_size IS NULL OR batch_size <= 0 THEN
        RAISE EXCEPTION 'batch_size must be positive';
    END IF;

    WHILE start_n <= total_rows LOOP
        end_n := least(start_n + batch_size - 1, total_rows);

        INSERT INTO m2_course.courses (
            id, school_id, name, code, description, created_by,
            status, end_at, created_at, updated_at
        )
        SELECT
            md5('m10-deep-course:' || n)::uuid,
            '10000000-0000-0000-0000-000000000001'::uuid,
            '深分页演示课程 ' || lpad(n::text, 9, '0'),
            'DEMO-DEEP-' || lpad(n::text, 9, '0'),
            (ARRAY[
                '用于验证 Elasticsearch search_after 深分页的合成课程。',
                '合成数据：荷塘月色教学设计与课堂互动。',
                '合成数据：数学教学论与结构化面试训练。',
                '合成数据：语文教学论与微格教学实训。',
                '合成数据：课程编码、简介与教师信息。',
                '合成数据：标题 > 描述 > 正文排序与关键词高亮。'
            ])[1 + floor(random() * 6)::int] || ' #' || n,
            '20000000-0000-0000-0000-000000000012'::uuid,
            'active',
            now() + interval '365 days',
            now() - (random() * interval '730 days'),
            now() - (random() * interval '730 days')
        FROM generate_series(start_n, end_n) AS n
        ON CONFLICT DO NOTHING;

        GET DIAGNOSTICS inserted = ROW_COUNT;
        COMMIT;

        RAISE NOTICE 'M10 deep courses: % / % (batch inserted %)',
            end_n, total_rows, inserted;

        start_n := end_n + 1;
    END LOOP;

    ANALYZE m2_course.courses;
END;
$$;

CALL m10_seed_deep_courses(:count, :batch_size);
