# Chạy IceEnglish bằng Docker Compose (local)

Compose chạy PostgreSQL, backend Spring Boot và frontend trên máy local:

- Frontend: <http://localhost:5173>
- Backend: <http://localhost:8080>
- PostgreSQL: chỉ truy cập được từ các container trong Compose network

Yêu cầu Docker Desktop đang chạy và Docker Compose plugin được cài.

## Khởi động

Tạo file môi trường local từ mẫu:

```powershell
Copy-Item .env.example .env
```

Điền `DB_PASSWORD` bằng mật khẩu local ngẫu nhiên và `JWT_SECRET` bằng khóa
Base64 ngẫu nhiên ít nhất 32 byte sau giải mã. Có thể tạo JWT secret bằng:

```powershell
$bytes = New-Object byte[] 48
$rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
$rng.GetBytes($bytes)
$rng.Dispose()
[Convert]::ToBase64String($bytes)
```

Sau đó từ thư mục gốc repository:

```powershell
docker compose up --build -d
docker compose ps
docker compose logs -f backend
```

Backend dùng cấu hình mặc định cho local, trong đó Hibernate tự cập nhật schema.
Không dùng cấu hình này cho production; production cần profile `prod`, migration
được kiểm tra riêng và các secret production độc lập.

## Dừng và reset dữ liệu

```powershell
docker compose down
```

Giữ nguyên volume PostgreSQL. Chỉ khi muốn xóa toàn bộ dữ liệu local mới chạy:

```powershell
docker compose down --volumes
```
