-- Lượt làm bài của khách, trước đây chỉ nằm trong RAM của backend.
CREATE TABLE IF NOT EXISTS guest_attempts (
    id uuid PRIMARY KEY,
    exam_id uuid NOT NULL,
    mode varchar(20) NOT NULL,
    started_at timestamp without time zone NOT NULL,
    submitted_at timestamp without time zone,
    total_questions integer NOT NULL,
    total_correct integer,
    part_order jsonb NOT NULL,
    part_seconds jsonb NOT NULL,
    recommended_times jsonb NOT NULL,
    active_part_id uuid,
    active_part_started_at timestamp without time zone,
    answers jsonb
);

CREATE INDEX IF NOT EXISTS idx_guest_attempts_started ON guest_attempts (started_at);
CREATE INDEX IF NOT EXISTS idx_guest_attempts_exam ON guest_attempts (exam_id, started_at);
