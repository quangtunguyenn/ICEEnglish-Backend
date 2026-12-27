-- Ảnh đại diện chọn từ nhân vật có sẵn của ICE, không nhận ảnh tải lên vì phần lớn học viên dưới 18 tuổi.
ALTER TABLE users ADD COLUMN IF NOT EXISTS avatar varchar(10);
