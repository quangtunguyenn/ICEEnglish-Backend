-- Chuỗi "Giả sử": mỗi tuần một câu hỏi, đếm số bạn tham gia theo trường. Nội dung từng tuần do quản trị viên
-- nhập trong mục Chiến dịch, không để ở đây vì kho mã nguồn đang mở công khai.
CREATE TABLE IF NOT EXISTS campaign_rounds (
    week integer PRIMARY KEY,
    opens_on date NOT NULL,
    situation varchar(160) NOT NULL,
    topic varchar(120),
    question varchar(2000),
    option_a varchar(400),
    option_b varchar(400),
    option_c varchar(400),
    option_d varchar(400),
    answer varchar(1),
    explanation varchar(2000),
    video_url varchar(300),
    from_aca boolean NOT NULL,
    published boolean NOT NULL,
    winner varchar(80),
    updated_at timestamp without time zone NOT NULL,
    CONSTRAINT campaign_rounds_answer_check CHECK (answer IN ('A', 'B', 'C', 'D'))
);

-- Không có tên, số điện thoại hay địa chỉ mạng. participant là mã băm để mỗi máy tính một lượt mỗi tuần.
CREATE TABLE IF NOT EXISTS campaign_entries (
    week integer NOT NULL,
    participant varchar(64) NOT NULL,
    school varchar(80) NOT NULL,
    other_school varchar(80),
    choice varchar(1) NOT NULL,
    correct boolean NOT NULL,
    idea varchar(200),
    created_at timestamp without time zone NOT NULL,
    PRIMARY KEY (week, participant),
    CONSTRAINT fk_campaign_entries_round FOREIGN KEY (week) REFERENCES campaign_rounds (week) ON DELETE CASCADE
);
CREATE INDEX IF NOT EXISTS idx_campaign_entries_school ON campaign_entries (week, school, created_at);

-- Học sinh biết ICE qua kênh nào (tiktok, facebook, zalo...), để biết nên dồn sức vào đâu.
ALTER TABLE enrollments ADD COLUMN IF NOT EXISTS source varchar(40);
