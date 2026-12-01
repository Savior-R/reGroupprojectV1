-- M3 dialogue UI grouping: expose dialogue id / round on persisted session texts.
ALTER TABLE m3_classroom.session_texts
    ADD COLUMN dialogue_id uuid;

ALTER TABLE m3_classroom.session_texts
    ADD COLUMN turn_no integer;

CREATE INDEX idx_session_texts_dialogue
    ON m3_classroom.session_texts (session_id, dialogue_id, turn_no, at_ms);
