ALTER TABLE grade_snapshot_row ADD COLUMN cursor_id uuid NOT NULL DEFAULT gen_random_uuid();
CREATE UNIQUE INDEX grade_snapshot_cursor ON grade_snapshot_row(snapshot_id,cursor_id);
