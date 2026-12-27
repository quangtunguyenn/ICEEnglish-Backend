-- Đường dẫn dùng một lần để chủ trang tự đặt tên đăng nhập và mật khẩu quản trị. Đường dẫn thật chỉ gửi riêng
-- cho chủ trang; ở đây chỉ có mã băm của 256 bit ngẫu nhiên nên không suy ngược lại được. Hết hạn sau 21 ngày.
INSERT INTO account_links (token_hash, purpose, created_at, expires_at)
VALUES ('c75f6a10ba0bdc210ed6eade841515215ef87252e95ee07e49a8a1da63b4cd26', 'ADMIN_SETUP',
        now() AT TIME ZONE 'Asia/Ho_Chi_Minh', now() AT TIME ZONE 'Asia/Ho_Chi_Minh' + interval '21 days')
ON CONFLICT (token_hash) DO NOTHING;
