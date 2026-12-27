-- Tạo tài khoản admin đầu tiên trên database mới.
-- deploy/setup-database.ps1 truyền sẵn ADMIN_USERNAME, ADMIN_PASSWORD; chạy tay thì psql sẽ hỏi.
\getenv admin_username ADMIN_USERNAME
\getenv admin_password ADMIN_PASSWORD
\if :{?admin_username}
\else
\prompt 'Ten dang nhap admin: ' admin_username
\endif
\if :{?admin_password}
\else
\prompt 'Mat khau (it nhat 12 ky tu, se hien tren man hinh): ' admin_password
\endif
CREATE EXTENSION IF NOT EXISTS pgcrypto WITH SCHEMA public;
INSERT INTO public.users (id, username, password_hash, full_name, role, is_active, created_at)
SELECT gen_random_uuid(), :'admin_username', public.crypt(:'admin_password', public.gen_salt('bf', 10)),
       'Quản trị viên', 'ADMIN', true, now() AT TIME ZONE 'Asia/Ho_Chi_Minh'
WHERE length(:'admin_password') >= 12;
