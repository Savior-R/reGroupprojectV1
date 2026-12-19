-- Demo-only refresh for student.a01's retained training record.
-- Loaded only from classpath:db/demo; never part of test / prod locations.
--
-- V900/V901 seeded the demo training record with a fixed expires_at of
-- 2026-12-03. Records are retained for one month (08 §7), and the M6 cleanup
-- job physically removes expired records together with their session and
-- evaluation. A demo database opened after that date therefore starts with an
-- empty training record list. Recreate the same session / meta / record /
-- evaluation with timestamps relative to this migration so the training
-- records page and report stay demo-able whenever the database is built.

INSERT INTO m3_classroom.sessions
  (id, session_type, task_id, course_id, student_account_id, mode, status, attempt_no,
   started_at, ended_at, duration_ms, stream_offsets)
VALUES
  ('70000000-0000-0000-0000-000000000006', 'training', NULL,
   '40000000-0000-0000-0000-000000000101', '20000000-0000-0000-0000-000000000101',
   'free', 'evaluated', 1, now() - interval '2 days',
   now() - interval '2 days' + interval '12 minutes', 720000, '{}'::jsonb)
ON CONFLICT (id) DO UPDATE
SET status = 'evaluated',
    started_at = EXCLUDED.started_at,
    ended_at = EXCLUDED.ended_at,
    duration_ms = EXCLUDED.duration_ms,
    updated_at = now();

INSERT INTO m6_training.training_session_meta
  (session_id, template_id, publication_id, training_level, effective_config_snapshot)
VALUES
  ('70000000-0000-0000-0000-000000000006', 'A0000000-0000-0000-0000-000000000001',
   'A0000000-0000-0000-0000-000000000002', 'progressive',
   $train_eff$
      {
        "schema_version": 2,
        "template_id": "A0000000-0000-0000-0000-000000000001",
        "publication_id": "A0000000-0000-0000-0000-000000000002",
        "training_level": "progressive",
        "course_id": "40000000-0000-0000-0000-000000000101",
        "topic": "荷塘月色",
        "duration": {"recommended_seconds": 900, "max_seconds": 1200},
        "weights": {"content": 30, "expression": 20, "interaction": 20, "board": 15, "time": 15},
        "virtual_students": [
          {"name": "林小雨", "avatar": "avatar-01", "personality_text": "性格外向，喜欢提问，但有时注意力不集中。", "activity": 0.60, "question_rate": 0.50, "ability": 0.70, "attention_baseline": 0.50, "discipline_probability": 0.40, "seat_no": 1, "sort_order": 1},
          {"name": "陈子航", "avatar": "avatar-02", "personality_text": "安静认真，回答问题前会先思考。", "activity": 0.50, "question_rate": 0.30, "ability": 0.60, "attention_baseline": 0.70, "discipline_probability": 0.20, "seat_no": 2, "sort_order": 2},
          {"name": "周可欣", "avatar": "avatar-03", "personality_text": "活泼好动，容易和同桌说话。", "activity": 0.70, "question_rate": 0.60, "ability": 0.50, "attention_baseline": 0.40, "discipline_probability": 0.60, "seat_no": 3, "sort_order": 3}
        ],
        "reference_material": {
          "filename": "荷塘月色.txt",
          "object_key": "materials/10000000-0000-0000-0000-000000000001/40000000-0000-0000-0000-000000000101/60000000-0000-0000-0000-000000000001/63000000-0000-0000-0000-000000000001.txt",
          "mime": "text/plain",
          "size": 2048,
          "parsed_text": "曲曲折折的荷塘上面，弥望的是田田的叶子。叶子出水很高，像亭亭的舞女的裙。层层的叶子中间，零星地点缀着些白花。",
          "char_count": 80
        }
      }
      $train_eff$::jsonb)
ON CONFLICT (session_id) DO UPDATE
SET template_id = EXCLUDED.template_id,
    publication_id = EXCLUDED.publication_id,
    training_level = EXCLUDED.training_level,
    effective_config_snapshot = EXCLUDED.effective_config_snapshot;

INSERT INTO m6_training.training_records
  (id, training_session_id, student_account_id, template_id, publication_id,
   selected_at, expires_at, status)
VALUES
  ('A0000000-0000-0000-0000-000000000011', '70000000-0000-0000-0000-000000000006',
   '20000000-0000-0000-0000-000000000101', 'A0000000-0000-0000-0000-000000000001',
   'A0000000-0000-0000-0000-000000000002', now() - interval '2 days',
   now() + interval '28 days', 'evaluated')
ON CONFLICT (id) DO UPDATE
SET training_session_id = EXCLUDED.training_session_id,
    student_account_id = EXCLUDED.student_account_id,
    template_id = EXCLUDED.template_id,
    publication_id = EXCLUDED.publication_id,
    selected_at = EXCLUDED.selected_at,
    expires_at = EXCLUDED.expires_at,
    status = 'evaluated',
    deleted_at = NULL,
    updated_at = now();

DELETE FROM m4_eval.evaluations
WHERE (source_type = 'training_record'
       AND source_id = 'a0000000-0000-0000-0000-000000000011')
   OR id = '80000000-0000-0000-0000-000000000011';

INSERT INTO m4_eval.evaluations (
    id, source_type, source_id, submission_id, training_record_id, session_id, task_id,
    course_id, student_account_id, mode, status, total_score, weights,
    task_config_version, training_config_version, model_version, prompt_version,
    rubric_version, attempt_count, warnings, partial_reasons, started_at, completed_at)
VALUES (
    '80000000-0000-0000-0000-000000000011', 'training_record',
    'a0000000-0000-0000-0000-000000000011', NULL,
    'a0000000-0000-0000-0000-000000000011',
    '70000000-0000-0000-0000-000000000006',
    '60000000-0000-0000-0000-000000000001',
    '40000000-0000-0000-0000-000000000101',
    '20000000-0000-0000-0000-000000000101',
    'free', 'completed', 84.50,
    '{"content": 30, "expression": 20, "interaction": 20, "board": 15, "time": 15}'::jsonb,
    NULL, 1, 'mock-v1', 'p1', 'r1', 1, '[]'::jsonb, '[]'::jsonb,
    now() - interval '2 days' + interval '10 minutes',
    now() - interval '2 days' + interval '15 minutes')
ON CONFLICT DO NOTHING;

INSERT INTO m4_eval.dimension_scores
    (evaluation_id, dimension, score, sub_scores, sub_confidences, confidence)
VALUES
    ('80000000-0000-0000-0000-000000000011', 'content', 86.00,
     '{"content": 86}'::jsonb, '{"content": 0.9}'::jsonb, 0.90),
    ('80000000-0000-0000-0000-000000000011', 'expression', 82.00,
     '{"expression": 82}'::jsonb, '{"expression": 0.9}'::jsonb, 0.90),
    ('80000000-0000-0000-0000-000000000011', 'interaction', 80.00,
     '{"interaction": 80}'::jsonb, '{"interaction": 0.9}'::jsonb, 0.90),
    ('80000000-0000-0000-0000-000000000011', 'board', 88.00,
     '{"board": 88}'::jsonb, '{"board": 0.9}'::jsonb, 0.90),
    ('80000000-0000-0000-0000-000000000011', 'time', 87.00,
     '{"time": 87}'::jsonb, '{"time": 0.9}'::jsonb, 0.90)
ON CONFLICT (evaluation_id, dimension) DO NOTHING;

INSERT INTO m4_eval.issues
    (id, evaluation_id, dimension, start_ms, end_ms, severity, evidence, suggestion,
     is_suggestion, suggestion_rank, sort_order)
VALUES
    ('b0000000-0000-0000-0000-000000000001',
     '80000000-0000-0000-0000-000000000011', 'content', 12000, 18000, 'high',
     '提问后等待时间不足', '提问后至少等待 3 秒，再点名或补充', true, 1, 1),
    ('b0000000-0000-0000-0000-000000000002',
     '80000000-0000-0000-0000-000000000011', 'interaction', 42000, 50000, 'medium',
     '只叫了前排学生', '扩大提问覆盖面，兼顾后排学生', true, 2, 2),
    ('b0000000-0000-0000-0000-000000000003',
     '80000000-0000-0000-0000-000000000011', 'expression', 61000, 72000, 'low',
     '语速偏快', '在重点段落放慢语速', false, NULL, 3)
ON CONFLICT (id) DO NOTHING;
