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

5. Giới hạn số lượt gửi dựa vào địa chỉ người dùng, mặc định lấy phần tử đầu của `X-Forwarded-For` mà người gửi tự giả được.
   Muốn chặt hơn thì tìm một header do chính proxy ghi đè (ví dụ `CF-Connecting-IP` khi đứng sau Cloudflare): gửi thử một request
   tự điền sẵn header đó và chắc rằng máy chủ vẫn nhận địa chỉ thật, rồi đặt tên header vào biến `CLIENT_ADDRESS_HEADER`.
   Chưa kiểm tra thì để nguyên.

Render free có 0,1 CPU nên mỗi lượt đăng nhập mất khoảng 1 giây. Tối đa khoảng 10 em được chờ, mỗi em chờ nhiều nhất 5 giây;
đông hơn thì trang báo thử lại sau vài giây, để những bạn đang làm bài không bị chậm theo.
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

## 8. Gửi email tự động (Resend, miễn phí 100 thư/ngày, 3.000 thư/tháng)

Chưa có khóa thì website vẫn chạy: học sinh dùng tài khoản và ghi danh bình thường, chỉ là không có thư gửi đi, và quên mật khẩu phải nhờ
quản trị tạo liên kết đặt lại (Quản trị > Tài khoản).

1. Tạo tài khoản tại https://resend.com, vào **Domains > Add domain**, nhập `iceenglish.vn`.
2. Resend đưa vài bản ghi DNS. Mở Cloudflare > `iceenglish.vn` > **DNS > Records**, thêm đúng từng bản ghi, để **Proxy: DNS only**.
   Quay lại Resend bấm **Verify**.
3. **API Keys > Create API key**, quyền **Sending access**, chỉ cho tên miền này.
4. Render > `iceenglish-api` > **Environment** > thêm `RESEND_API_KEY` > **Save, rebuild, and deploy**.
5. Quản trị > Cài đặt website: mục Email phải báo đã bật. Bấm "Quên mật khẩu" bằng email của mình để thử.

Biến tùy chọn: `MAIL_FROM` (mặc định `ICE English <hoc@iceenglish.vn>`), `SITE_URL` (mặc định `https://iceenglish.vn`).
Hệ thống tự dừng ở 95 thư mỗi ngày để chừa phần cho gói miễn phí. Render free chặn SMTP nên không dùng được Gmail SMTP.

**Nhận thư ở contact@iceenglish.vn:** Cloudflare > `iceenglish.vn` > **Email > Email Routing > Get started**, tạo địa chỉ `contact`, chuyển về
Gmail của ICE, bấm liên kết xác nhận trong Gmail. Tên miền hiện chưa có bản ghi MX nên trước khi làm bước này không thư nào tới được.

## 9. Đăng nhập bằng Google (tùy chọn, miễn phí)

1. https://console.cloud.google.com > dự án ICEEnglish > **APIs & Services > OAuth consent screen**: chọn External, điền tên và email, **Publish**.
2. **Credentials > Create credentials > OAuth client ID > Web application**. Authorized JavaScript origins: `https://iceenglish.vn` và
   `https://www.iceenglish.vn`. Không cần redirect URI, không cần client secret.
3. Chép **Client ID** vào Quản trị > Cài đặt website > Google Client ID.

Google chặn đăng nhập trong trình duyệt của Facebook, Zalo, TikTok, nên ở đó nút tự ẩn và học sinh dùng email với mật khẩu.

## 10. Nhận học phí tự động (SePay, tùy chọn)

Nhập tài khoản ngân hàng ở Quản trị > Cài đặt website, trang ghi danh sẽ hiện mã VietQR có sẵn số tiền và mã đơn. **Quét thử bằng ứng dụng
ngân hàng thật và chuyển thử một khoản nhỏ trước khi mở cho học sinh.** Khi chưa có SePay, quản trị đối chiếu rồi bấm xác nhận từng đơn.

Muốn tự xác nhận: tạo tài khoản SePay, liên kết ngân hàng, thêm webhook:

- URL `https://iceenglish-api.onrender.com/api/v1/payments/sepay`, sự kiện **Có tiền vào**, kiểu chứng thực **API Key**.
- Đặt đúng khóa đó vào `SEPAY_API_KEY` trên Render.

## 11. Tài khoản quản trị đầu tiên

Migration V23 chỉ lưu mã băm của **một** liên kết tạo quản trị, dùng một lần, hết hạn sau 21 ngày kể từ lần triển khai đầu. Bản gốc được đưa
riêng cho chủ dự án, không nằm trong repo. Mở liên kết, đặt tên đăng nhập và mật khẩu. Các quản trị viên sau tạo trong Quản trị > Tài khoản.

## 12. Chiến dịch hằng tuần

- Quản trị > **Chiến dịch**: mỗi tuần một bài, tối đa 40 câu, tự mở theo ngày. Tuần 0 là tuần chạy thử. Nút **Nhập từ tệp** nhận tệp JSON nhiều tuần;
  mọi tuần nhập vào đều là bản nháp, chỉ hiện khi bấm đăng.
- **Hai người kiểm tra đáp án trước khi đăng.** Repo đang công khai: không đưa tệp câu hỏi hay giọng đọc vào git. Logo trường trên áo nhân vật được dùng theo xác nhận của ICE ngày 28/12/2026.
- Bài làm ẩn danh, bảng trường chỉ đếm số bạn. Phiếu giữ chỗ tự xóa sau 270 ngày; học sinh tự xóa được trên trang vé.
- Liên kết trong tiểu sử TikTok: `https://iceenglish.vn/?nguon=tiktok`.

## 13. Trợ lý AI

Chạy bằng Cloudflare Workers AI, 10.000 neuron miễn phí mỗi ngày, làm mới lúc 7:00 sáng giờ Việt Nam. Hết lượt hoặc AI lỗi thì website dùng câu trả lời
soạn sẵn, không phát sinh tiền ở gói Workers Free.

Phạm vi được kiểm soát ở `worker/knowledge.js` và `worker/ai.js` của frontend:

1. Mỗi câu hỏi được phân loại trước. Chỉ câu về tiếng Anh, việc học hoặc ICE mới tới bước trả lời; câu ngoài lề nhận một lời từ chối cố định.
2. Không phân loại được thì không trả lời bằng AI.
3. Mô hình trả lời còn có dấu hiệu tự báo ngoài lề, gặp dấu này website thay toàn bộ bằng lời từ chối.
4. AI chỉ biết thông tin ICE có trong `worker/knowledge.js` và Cài đặt website, không được tự nêu ưu đãi hay cam kết điểm.

Đổi học phí, lịch học thì sửa trong Cài đặt website và `src/config/site.js`, chạy lại kiểm thử `worker/worker.test.js`.

## 14. Kho ảnh Cloudinary (miễn phí 25 credit/tháng)

Ảnh giảng viên, ảnh bìa bài đọc và ảnh trong đề nằm ở Cloudinary, trong thư mục `ice/`. Máy chủ chỉ ký vé, trình duyệt
của quản trị viên tải ảnh thẳng lên Cloudinary nên Render không tốn băng thông.

1. Vào Cloudinary, **Settings > API Keys**, chép Cloud name, API Key và API Secret.
2. Vào Render, dịch vụ `iceenglish-backend`, **Environment**, thêm `CLOUDINARY_CLOUD_NAME`, `CLOUDINARY_API_KEY`,
   `CLOUDINARY_API_SECRET`, rồi bấm **Save, rebuild, and deploy**. Không ghi ba giá trị này vào file trong repo.
3. Mở trang quản trị, mục **Kho ảnh**, thêm thử một ảnh.

Chưa có ba biến này thì website vẫn chạy: ảnh giảng viên lưu trong database như trước, mục Kho ảnh báo chưa nối.
Đổi khóa: tạo khóa mới trong Cloudinary, thay trên Render, rồi mới xóa khóa cũ.

## Khi nào nâng cấp

Database trên 700 MB; Neon dùng quá 80% giờ hoặc băng thông tháng; thường xuyên trên 100 học sinh cùng lúc; hoặc bắt đầu
thu phí. Gói miễn phí không cam kết hoạt động liên tục, không nên dùng cho kỳ thi quan trọng.
