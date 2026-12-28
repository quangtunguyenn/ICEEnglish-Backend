-- Bản cũ tự điền buổi chữa 20:00 Chủ nhật cho mọi tập. Bỏ các giờ tự điền đó; giờ ICE tự chọn từ bản mới
-- (lưu sau 17:52 ngày 28/12/2026) thì giữ nguyên.
UPDATE campaign_rounds SET session_at = NULL
WHERE updated_at < timestamp '2026-12-28 17:52'
    AND session_at = opens_on + ((7 - extract(dow FROM opens_on)::int) % 7) + time '20:00';
