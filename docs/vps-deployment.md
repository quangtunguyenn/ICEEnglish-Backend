# Triển khai IceEnglish lên VPS Ubuntu 24.04

Production Compose dùng PostgreSQL 18, backend Spring profile `prod`, frontend
và Caddy để cấp TLS tự động. File này không chứa secret và không tự chạy lệnh
trên VPS.

## Trước khi triển khai

1. Tạo SSH key Ed25519 trên máy quản trị và cài **public key** vào VPS qua
   trang quản trị nhà cung cấp. Không gửi private key, mật khẩu hoặc secret qua
   chat.
2. Tạo DNS records tại nhà đăng ký domain:
   - `A @` trỏ đến IPv4 của VPS.
   - `A api` trỏ đến IPv4 của VPS.
   - `CNAME www` trỏ đến `iceenglish.vn`.
   - Không tạo `AAAA` nếu VPS chưa được cấp IPv6.
3. Mở inbound TCP `80` và `443`; chỉ cho phép TCP `22` từ IP quản trị tin cậy.
   Không mở cổng PostgreSQL hoặc backend.
4. Sao lưu database nguồn, kiểm tra bản backup có thể restore và lên kế hoạch
   tạm dừng ghi dữ liệu trong lúc dump/import để không bỏ sót thay đổi mới.
5. Chạy tay các migration còn thiếu tới hết V20 trên đúng database. Từ V21, Flyway
   tự chạy khi backend khởi động với profile `prod`; `ddl-auto=validate` chỉ kiểm
   tra bảng có khớp hay không. Không chạy lại toàn bộ SQL một cách mù quáng.
6. Khi chuyển source từ Windows, sử dụng công cụ lưu và giải nén archive hỗ trợ
   tên file UTF-8. Frontend Docker build kiểm tra tên và nội dung ảnh vinh danh;
   không bỏ qua bước kiểm tra nếu tên file bị sai mã hóa trên Linux.

## Cấu hình secret và chạy

Từ thư mục gốc repository, Tạo `.env.production` dựa trên
`env.production.example`. Đặt riêng `POSTGRES_ADMIN_PASSWORD` và `DB_PASSWORD`
bằng mật khẩu ngẫu nhiên; ứng dụng dùng role riêng `iceenglish_app`, không
dùng superuser `postgres`. Role này là chủ các bảng trong schema `public` vì Flyway
dùng chính nó để nâng cấp bảng. Tạo `JWT_SECRET` ngẫu nhiên Base64 có ít nhất 32 byte
sau giải mã. Không commit file này.

Chỉ chạy sau khi DNS đã phân giải đúng về VPS, firewall đã mở TCP `80`/`443`,
database đã được restore và schema đã được kiểm tra. Sau khi restore dump vào
database, chạy lại script cấp quyền để role ứng dụng thành chủ các bảng đã được
nhập; bỏ qua bước này thì Flyway báo `must be owner of table` và backend không
khởi động được:

```sh
docker compose --env-file .env.production -f compose.production.yaml exec -T db sh /docker-entrypoint-initdb.d/10-create-app-user.sh
docker compose --env-file .env.production -f compose.production.yaml config --quiet
docker compose --env-file .env.production -f compose.production.yaml up --build -d
docker compose --env-file .env.production -f compose.production.yaml ps
docker compose --env-file .env.production -f compose.production.yaml logs --tail 100 backend
```

Caddy tự xin/gia hạn TLS cho `iceenglish.vn`, `www.iceenglish.vn` và
`api.iceenglish.vn`. `www` được chuyển hướng về domain gốc. Backend override
bind address thành `0.0.0.0` bên trong container để Caddy truy cập được; backend
và DB không publish port ứng dụng lên host. Network `data` chỉ dành cho backend
và DB. Cổng Grafana được publish riêng trên loopback host như mô tả bên dưới.

## Giám sát Docker production

Đặt `GRAFANA_ADMIN_PASSWORD` trong `.env.production` trước khi chạy Compose,
kể cả khi chưa bật profile monitoring.
Khởi động giám sát cùng stack:

```sh
docker compose --env-file .env.production -f compose.production.yaml --profile monitoring up -d
```

Prometheus và node exporter chia sẻ network namespace của backend để truy cập
management endpoint qua loopback. Grafana được publish trên host tại
`127.0.0.1:3001`; dùng `ssh -L 3001:127.0.0.1:3001 root@<VPS>` và mở
`http://localhost:3001`. Đăng nhập bằng `admin` và mật khẩu Grafana trong file
môi trường trên VPS. Grafana cũng lắng nghe trong các mạng nội bộ của backend;
không reverse-proxy nó ra Internet. Sau khi backend bị recreate, chạy lại
Compose với profile monitoring để tạo lại các container dùng chung namespace.
Node exporter đọc CPU, RAM và filesystem host; network metrics có thể phản ánh
namespace container thay vì tất cả interface host. Chưa cấu hình kênh cảnh báo.

Không dùng `down --volumes` trên production; lệnh đó xóa các volume chứa DB và
TLS certificates. Trước khi nâng cấp image PostgreSQL major hoặc thao tác volume,
phải có backup đã kiểm tra khôi phục.
