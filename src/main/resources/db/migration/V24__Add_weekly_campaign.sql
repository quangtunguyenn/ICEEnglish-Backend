-- Chuỗi "Giả sử mai thi": mỗi tuần một bài 5 tới 40 câu, đếm số bạn có Điểm giả sử theo trường và theo lớp.
-- Nội dung từng tuần do quản trị viên nhập trong mục Chiến dịch, không để ở đây vì kho mã nguồn đang mở công khai.
CREATE TABLE IF NOT EXISTS campaign_rounds (
    week integer PRIMARY KEY,
    opens_on date NOT NULL,
    title varchar(160) NOT NULL,
    topic varchar(120),
    source varchar(160),
    minutes integer NOT NULL,
    content text NOT NULL,
    question_count integer NOT NULL,
    invite_line varchar(240),
    main_button varchar(10) NOT NULL,
    session_at timestamp without time zone,
    session_url varchar(500),
    exam_id uuid,
    video_url varchar(300),
    published boolean NOT NULL,
    winner varchar(80),
    video_views integer,
    fix_note varchar(300),
    updated_at timestamp without time zone NOT NULL,
    CONSTRAINT campaign_rounds_button_check CHECK (main_button IN ('EXAM', 'TEACHER', 'CLASS', 'PARENTS', 'JOIN'))
);

CREATE TABLE IF NOT EXISTS campaign_classes (
    code varchar(12) PRIMARY KEY,
    school varchar(80) NOT NULL,
    name varchar(20) NOT NULL,
    created_at timestamp without time zone NOT NULL,
    CONSTRAINT uk_campaign_classes_name UNIQUE (school, name)
);

-- Không có tên, số điện thoại hay địa chỉ mạng. participant là mã băm để mỗi máy tính một lượt mỗi tuần.
-- answers: mỗi câu một ký tự A, B, C, D hoặc dấu gạch khi chưa làm, để thầy biết câu nào nhiều bạn sai.
CREATE TABLE IF NOT EXISTS campaign_entries (
    week integer NOT NULL,
    participant varchar(64) NOT NULL,
    school varchar(80) NOT NULL,
    other_school varchar(80),
    takes_exam varchar(5),
    answers varchar(40) NOT NULL,
    answered integer NOT NULL,
    correct integer NOT NULL,
    seconds integer NOT NULL,
    class_code varchar(12),
    teacher_question varchar(200),
    created_at timestamp without time zone NOT NULL,
    PRIMARY KEY (week, participant),
    CONSTRAINT fk_campaign_entries_round FOREIGN KEY (week) REFERENCES campaign_rounds (week) ON DELETE CASCADE,
    CONSTRAINT fk_campaign_entries_class FOREIGN KEY (class_code) REFERENCES campaign_classes (code) ON DELETE SET NULL,
    CONSTRAINT campaign_entries_takes_exam_check CHECK (takes_exam IN ('YES', 'MAYBE', 'NO'))
);
CREATE INDEX IF NOT EXISTS idx_campaign_entries_school ON campaign_entries (week, school, created_at);
CREATE INDEX IF NOT EXISTS idx_campaign_entries_class ON campaign_entries (class_code, week, created_at);

-- Bạn giữ chỗ thi trọn đề và dự buổi chữa. id là mã vé, chỉ người giữ chỗ và quản trị viên có.
CREATE TABLE IF NOT EXISTS campaign_seats (
    id uuid PRIMARY KEY,
    week integer NOT NULL,
    name varchar(60) NOT NULL,
    phone varchar(10) NOT NULL,
    school varchar(80),
    source varchar(40),
    score_note varchar(120),
    session_at timestamp without time zone,
    attempt_id uuid,
    attended boolean NOT NULL,
    consent_at timestamp without time zone NOT NULL,
    created_at timestamp without time zone NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_campaign_seats_created ON campaign_seats (created_at);

-- Học sinh biết ICE qua kênh nào (tiktok, facebook, zalo...), để biết nên dồn sức vào đâu.
ALTER TABLE enrollments ADD COLUMN IF NOT EXISTS source varchar(40);
