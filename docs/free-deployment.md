# Triển khai miễn phí: Cloudflare + Render (tạm thời) + Neon

| Phần | Dịch vụ | File liên quan |
|---|---|---|
| Frontend | Cloudflare Workers (trang tĩnh) | `frontend/ICEEnglishFrontend/wrangler.jsonc`, `.env.example` |
| Backend, đang dùng | Render free, Singapore | `Dockerfile`, `render.yaml`, `deploy/keepalive-worker.js` |
| Backend, khi cần mạnh hơn | Google Cloud Run, Singapore | `Dockerfile`, `deploy/cloudrun.sh` |
| Database | Neon, AWS Singapore | `deploy/schema.sql`, `deploy/create-admin.sql` |
| Backup | GitHub Actions | `.github/workflows/backup-database.yml` |

Không gửi mật khẩu hoặc khóa bí mật qua chat, không commit chúng vào repo.

**Repo backend phải để private trước khi bật backup:** ở repo công khai, người ngoài có thể tải file backup (dù đã mã hóa).

## 1. Database (Neon)

1. Tạo project: khu vực **AWS Singapore**, PostgreSQL 18. Đặt compute tối thiểu 0.25 CU, tối đa 1 CU.
2. Lấy chuỗi kết nối **trực tiếp** (tắt "Connection pooling", host không có `-pooler`).
3. Nạp dữ liệu, chọn **một** trong hai:
   - **Có bản sao lưu cũ:** khôi phục bằng `pg_restore --no-owner --no-acl -d "<chuỗi kết nối>" file.dump`,
     rồi chạy các migration còn thiếu trong `src/main/resources/db/migration`, gồm `V20__Create_guest_attempts.sql`.
   - **Không có bản sao lưu:** `psql "<chuỗi kết nối>" -1 -f deploy/schema.sql`, sau đó
     `psql "<chuỗi kết nối>" -f deploy/create-admin.sql` để tạo admin đầu tiên.

## 2. Backend (Render, tạm thời)

1. Đăng ký [render.com](https://render.com) bằng GitHub, cho phép truy cập repo `ICEEnglish-Backend`.
2. **New > Blueprint**, chọn repo và nhánh `redesign`. Render đọc `render.yaml` rồi hỏi ba giá trị:
   - `DB_URL`: `jdbc:postgresql://HOST/TEN_DB?sslmode=require` (không kèm tên đăng nhập, mật khẩu)
   - `DB_USERNAME`, `DB_PASSWORD`: lấy từ Neon
3. Khi báo **Live**, mở `https://....onrender.com/api/v1/ping`, phải thấy `ok`.
4. Giữ backend không ngủ: Cloudflare > Workers > tạo Worker, dán `deploy/keepalive-worker.js`, thêm biến
   `BACKEND_URL` và cron `*/10 * * * *`. Chỉ chạy **một** service free trên Render: hạn mức 750 giờ/tháng vừa đủ cho một.

Render free có 0,1 CPU nên mỗi lượt đăng nhập mất khoảng 1 giây và 30 em đăng nhập cùng lúc thì em cuối chờ khoảng 30 giây.
Render có thể khởi động lại bất cứ lúc nào; bài đang làm không mất nhưng web gián đoạn trong lúc đó.
Chuyển sang Cloud Run khi thường xuyên có trên 20 em cùng lúc: làm mục 2b, đổi `VITE_API_BASE_URL`, build lại frontend.

## 2b. Backend (Cloud Run, về sau)

1. Tạo project Google Cloud, bật thanh toán, đặt **Budget alert 1 USD** (Billing > Budgets & alerts).
   Cảnh báo chỉ gửi email, không tự chặn tiền.
2. Cài `gcloud`, chạy `gcloud auth login`, rồi từ thư mục gốc repo (Git Bash hoặc Linux):

   ```sh
   PROJECT_ID=ten-project \
   DB_URL='jdbc:postgresql://HOST/TEN_DB?sslmode=require' \
   DB_USERNAME=ten_user \
   bash deploy/cloudrun.sh
   ```

   Script hỏi mật khẩu database ở lần đầu, lưu vào Secret Manager, triển khai, tạo ping 5 phút/lần và in ra URL.
   Các lần cập nhật sau chạy lại đúng lệnh này.

## 3. Frontend (Cloudflare Workers, trang tĩnh)

1. Cloudflare > Compute > Workers & Pages > Create application > From Git repository, chọn `ICEEnglish-Frontend`.
2. Tên project phải là `iceenglish-frontend` (khớp `wrangler.jsonc`), nhánh `redesign`, build command `npm run build`,
   deploy command `npx wrangler deploy`.
3. Địa chỉ backend và khóa PostHog (đều công khai) nằm trong `.env.production` của repo frontend.
   Sửa file đó rồi push là web tự build lại.
4. Kiểm tra ở `https://iceenglish-frontend.quangtunguyenn.workers.dev`. Backend chỉ nhận các địa chỉ có trong
   `APP_CORS_ALLOWED_ORIGINS` (`render.yaml`).
5. Khi đã ổn, gắn `iceenglish.vn` và `www.iceenglish.vn` trong Settings > Domains & Routes, sau khi xóa bản ghi DNS cũ
   trỏ về VPS.

## 4. Backup

Thêm hai secret cho repo backend (Settings > Secrets and variables > Actions):

- `BACKUP_DATABASE_URL`: chuỗi `postgresql://...` của Neon.
- `BACKUP_PASSPHRASE`: ít nhất 16 ký tự. **Lưu thêm ở nơi khác: mất chuỗi này là không mở được backup.**

Workflow chạy 02:17 hằng ngày (database trên 100 MB thì chỉ Chủ nhật), khôi phục thử vào database tạm rồi mới mã hóa và
lưu 30 ngày. Lịch chỉ hoạt động khi file nằm trên nhánh mặc định. Chạy tay một lần để xác nhận trước khi tin dùng.

Khôi phục: tải artifact, rồi

```sh
gpg -o db.dump -d db.dump.gpg
pg_restore --no-owner --no-acl -d "<database mới, trống>" db.dump
```

## 5. Kiểm tra trước khi mở cho học sinh

- [ ] Đăng nhập admin và học sinh; tạo đề; khách làm và nộp bài.
- [ ] Deploy lại backend khi khách đang làm dở, sau đó nộp bài vẫn được.
- [ ] Workflow backup chạy tay thành công.
- [ ] PostHog nhận `$pageview`, `guest_exam_started`, `guest_exam_submitted`, `consultation_submitted`.

## 6. Báo có học sinh xin tư vấn qua Telegram (tùy chọn, miễn phí)

1. Trong Telegram, mở **@BotFather**, gửi `/newbot`, đặt tên. BotFather trả về một **token**.
2. Mở bot vừa tạo và gửi cho nó một tin bất kỳ. Muốn nhiều người cùng nhận thì tạo nhóm rồi thêm bot vào nhóm.
3. Mở **@userinfobot** để lấy **id** của mình (nhóm: thêm `@RawDataBot` vào nhóm, lấy số `chat.id`, thường bắt đầu bằng dấu trừ,
   rồi xóa bot đó khỏi nhóm).
4. Render > `iceenglish-api` > **Environment** > thêm `LEAD_TELEGRAM_BOT_TOKEN` và `LEAD_TELEGRAM_CHAT_ID` > **Save, rebuild, and deploy**.
5. Gửi thử một đăng ký trên website. Tin nhắn chỉ có năm sinh và mục tiêu; họ tên và số điện thoại xem trong trang quản trị.

Token cho phép người khác điều khiển bot: không gửi qua chat, không commit vào repo.

## 7. Nội dung khởi đầu

Đăng nhập trang quản trị. Khi website chưa có đề, trang **Tổng quan** hiện nút **Nạp bộ khởi đầu**: bấm một lần là có 1 đề luyện,
1 đề thi thử, 1 bài học có bài tập, 3 bộ từ vựng và 2 bài đọc do ICE English tự soạn, đăng sẵn và mở miễn phí cho khách (trừ bài học có
bài tập và một bài đọc dành cho học viên). Mạng đứt giữa chừng thì bấm **Nạp tiếp**, bài đã có không bị trùng.

**Giáo viên đọc lại các đề trong mục Đề thi → Xem trước.** Đề chưa ưng thì bấm **Gỡ đề**. File gốc nằm ở
`frontend/ICEEnglishFrontend/src/content/starter`.

## Khi nào nâng cấp

Database trên 700 MB; Neon dùng quá 80% giờ hoặc băng thông tháng; thường xuyên trên 100 học sinh cùng lúc; hoặc bắt đầu
thu phí. Gói miễn phí không cam kết hoạt động liên tục, không nên dùng cho kỳ thi quan trọng.
