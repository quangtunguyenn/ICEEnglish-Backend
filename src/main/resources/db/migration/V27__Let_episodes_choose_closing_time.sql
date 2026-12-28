-- Mỗi tập tự đặt giờ khóa sổ thay vì luôn là 18:00 Chủ nhật. Các tập đã có giữ đúng giờ cũ.
ALTER TABLE campaign_rounds ADD COLUMN IF NOT EXISTS closes_at timestamp without time zone;
UPDATE campaign_rounds SET closes_at = opens_on + (7 - extract(dow FROM opens_on)::int) + time '18:00' WHERE closes_at IS NULL;
ALTER TABLE campaign_rounds ALTER COLUMN closes_at SET NOT NULL;
