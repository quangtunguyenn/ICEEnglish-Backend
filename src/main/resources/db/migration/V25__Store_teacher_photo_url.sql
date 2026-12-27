-- Ảnh giảng viên nằm ở kho ảnh Cloudinary thì chỉ lưu đường dẫn. Chưa bật kho ảnh thì vẫn dùng cột teacher_photo như cũ.
ALTER TABLE site_settings ADD COLUMN IF NOT EXISTS teacher_photo_url varchar(500);
