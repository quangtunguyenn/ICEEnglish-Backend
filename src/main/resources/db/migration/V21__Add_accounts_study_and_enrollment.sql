-- Tài khoản miễn phí (MEMBER), đăng nhập bằng email hoặc Google, dữ liệu tự học, ghi danh và cài đặt trang.
-- Chỉ thêm, không xóa hay sửa dữ liệu đang có.

ALTER TABLE users ALTER COLUMN password_hash DROP NOT NULL;
ALTER TABLE users ADD COLUMN IF NOT EXISTS email varchar(254);
ALTER TABLE users ADD COLUMN IF NOT EXISTS email_verified boolean NOT NULL DEFAULT false;
ALTER TABLE users ADD COLUMN IF NOT EXISTS google_sub varchar(64);
ALTER TABLE users ADD COLUMN IF NOT EXISTS phone varchar(15);
ALTER TABLE users ADD COLUMN IF NOT EXISTS weekly_email boolean NOT NULL DEFAULT false;
ALTER TABLE users ADD COLUMN IF NOT EXISTS report_token uuid;
ALTER TABLE users ADD COLUMN IF NOT EXISTS sessions_valid_from timestamp without time zone;
ALTER TABLE users ADD COLUMN IF NOT EXISTS last_seen_at timestamp without time zone;
CREATE UNIQUE INDEX IF NOT EXISTS uk_users_email ON users (email);
CREATE UNIQUE INDEX IF NOT EXISTS uk_users_google_sub ON users (google_sub);
CREATE UNIQUE INDEX IF NOT EXISTS uk_users_report_token ON users (report_token);

-- Đường dẫn dùng một lần: đặt lại mật khẩu, kích hoạt tài khoản, xác nhận email, tạo quản trị viên.
-- Chỉ lưu mã băm nên ai đọc được database cũng không dùng được đường dẫn.
CREATE TABLE IF NOT EXISTS account_links (
    token_hash varchar(64) PRIMARY KEY,
    purpose varchar(20) NOT NULL,
    user_id uuid,
    email varchar(254),
    created_at timestamp without time zone NOT NULL,
    expires_at timestamp without time zone NOT NULL,
    used_at timestamp without time zone,
    CONSTRAINT account_links_purpose_check CHECK (purpose IN ('RESET', 'ACTIVATE', 'VERIFY_EMAIL', 'ADMIN_SETUP')),
    CONSTRAINT fk_account_links_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
);
CREATE INDEX IF NOT EXISTS idx_account_links_user ON account_links (user_id, purpose);

-- Từ đã lưu, sổ câu sai và tiến độ tự học. Mỗi loại một dòng cho mỗi tài khoản, trình duyệt tự gộp.
CREATE TABLE IF NOT EXISTS study_docs (
    user_id uuid NOT NULL,
    kind varchar(20) NOT NULL,
    version integer NOT NULL,
    data jsonb NOT NULL,
    updated_at timestamp without time zone NOT NULL,
    PRIMARY KEY (user_id, kind),
    CONSTRAINT study_docs_kind_check CHECK (kind IN ('words', 'mistakes', 'progress')),
    CONSTRAINT fk_study_docs_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
);

-- Một dòng duy nhất: những gì quản trị viên tự điền trong mục Cài đặt.
CREATE TABLE IF NOT EXISTS site_settings (
    id integer PRIMARY KEY,
    data jsonb NOT NULL,
    teacher_photo bytea,
    updated_at timestamp without time zone NOT NULL,
    updated_by varchar(100),
    CONSTRAINT site_settings_single_row CHECK (id = 1)
);

CREATE TABLE IF NOT EXISTS enrollments (
    id uuid PRIMARY KEY,
    code varchar(16) NOT NULL,
    user_id uuid,
    full_name varchar(150) NOT NULL,
    phone varchar(15) NOT NULL,
    email varchar(254),
    note varchar(500),
    amount integer NOT NULL,
    status varchar(12) NOT NULL,
    created_at timestamp without time zone NOT NULL,
    claimed_at timestamp without time zone,
    paid_at timestamp without time zone,
    confirmed_by varchar(100),
    payment_ref varchar(100),
    CONSTRAINT uk_enrollments_code UNIQUE (code),
    CONSTRAINT enrollments_amount_check CHECK (amount > 0),
    CONSTRAINT enrollments_status_check CHECK (status IN ('PENDING', 'CLAIMED', 'PAID', 'CANCELLED')),
    CONSTRAINT fk_enrollments_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE SET NULL
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_enrollments_payment_ref ON enrollments (payment_ref);
CREATE INDEX IF NOT EXISTS idx_enrollments_status ON enrollments (status, created_at DESC);

-- Bối cảnh giúp người gọi lại tư vấn đúng chỗ: điểm vừa làm, dạng yếu, trang gửi đăng ký.
ALTER TABLE consultation_requests ADD COLUMN IF NOT EXISTS note varchar(500);
ALTER TABLE consultation_requests ADD COLUMN IF NOT EXISTS source varchar(40);

-- Phễu theo ngày: chỉ đếm số lượt, không lưu ai đã làm gì.
CREATE TABLE IF NOT EXISTS daily_events (
    day date NOT NULL,
    name varchar(40) NOT NULL,
    total bigint NOT NULL,
    PRIMARY KEY (day, name)
);
