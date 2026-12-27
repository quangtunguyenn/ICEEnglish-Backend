-- Dọn dữ liệu lượt khách; giữ lại số câu đúng để thống kê. Không đụng tới bài làm của học sinh có tài khoản.
-- Phiên khách chỉ mở được trong 24 giờ nên sau 2 ngày không còn ai đọc đáp án chi tiết.
UPDATE guest_attempts
SET answers = NULL, part_order = '[]', part_seconds = '{}', recommended_times = '{}'
WHERE started_at < now() AT TIME ZONE 'Asia/Ho_Chi_Minh' - interval '2 days' AND part_order <> '[]';

DELETE FROM guest_attempts
WHERE started_at < now() AT TIME ZONE 'Asia/Ho_Chi_Minh' - interval '180 days';
