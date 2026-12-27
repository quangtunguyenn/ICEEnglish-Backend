# Tạo bảng và tài khoản admin trên database Neon mới. Chạy từ thư mục gốc repo:
#   powershell -ExecutionPolicy Bypass -File deploy\setup-database.ps1
$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [Text.Encoding]::UTF8
$psql = Get-ChildItem 'C:\Program Files\PostgreSQL\*\bin\psql.exe' -ErrorAction SilentlyContinue |
    Sort-Object FullName | Select-Object -Last 1 -ExpandProperty FullName
if (-not $psql) { throw 'Không tìm thấy psql. Hãy cài PostgreSQL.' }

function Read-Secret($prompt) {
    $secure = Read-Host $prompt -AsSecureString
    (New-Object System.Net.NetworkCredential('', $secure)).Password
}

$url = $env:NEON_URL
if (-not $url) { $url = Read-Secret 'Dán chuỗi kết nối Neon (sẽ hiện thành dấu *), rồi Enter' }
# Chấp nhận cả dạng: psql 'postgresql://...'; bắt buộc dùng kết nối trực tiếp, không qua pooler.
$url = ($url -replace '^\s*psql\s+', '').Trim().Trim("'").Trim('"') -replace '-pooler\.', '.'
if ($url -notmatch '^postgres(ql)?://([^:/@]+):[^@]+@([^/]+)/([^?]+)') {
    throw 'Chuỗi kết nối không đúng dạng postgresql://user:password@host/database'
}
$dbUser = $Matches[2]; $dbHost = $Matches[3]; $dbName = $Matches[4]
$env:PGCLIENTENCODING = 'UTF8'

$tables = & $psql -d $url -Atc "select count(*) from information_schema.tables where table_schema = 'public'"
if ($LASTEXITCODE -ne 0) { throw 'Không kết nối được. Kiểm tra lại chuỗi kết nối.' }
if ([int]$tables -gt 0) { throw "Database đã có $tables bảng. Script chỉ chạy trên database trống nên đã dừng, chưa thay đổi gì." }

if (-not $env:ADMIN_USERNAME) { $env:ADMIN_USERNAME = Read-Host 'Tên đăng nhập admin muốn tạo' }
while (-not $env:ADMIN_PASSWORD -or $env:ADMIN_PASSWORD.Length -lt 12) {
    $first = Read-Secret 'Mật khẩu admin (ít nhất 12 ký tự)'
    $second = Read-Secret 'Nhập lại mật khẩu admin'
    if ($first -cne $second) { Write-Host 'Hai lần nhập không khớp.' }
    elseif ($first.Length -lt 12) { Write-Host 'Mật khẩu quá ngắn.' }
    else { $env:ADMIN_PASSWORD = $first }
}

try {
    # Chung một transaction: lỗi giữa chừng thì database vẫn trống, chạy lại được.
    & $psql -d $url -q -1 -v ON_ERROR_STOP=1 -o NUL -f "$PSScriptRoot\schema.sql" -f "$PSScriptRoot\create-admin.sql"
    if ($LASTEXITCODE -ne 0) { throw 'Tạo bảng thất bại, database chưa bị thay đổi. Hãy gửi dòng lỗi ở trên.' }
} finally {
    Remove-Item Env:ADMIN_PASSWORD -ErrorAction SilentlyContinue
}
$result = & $psql -d $url -Atc "select (select count(*) from information_schema.tables where table_schema = 'public') || ' bảng, ' || (select count(*) from public.users where role = 'ADMIN') || ' admin'"
Write-Host ''
Write-Host "XONG: $result"
Write-Host 'Điền vào Render (mật khẩu DB_PASSWORD lấy trong Neon):'
Write-Host "  DB_URL      = jdbc:postgresql://$dbHost/$($dbName)?sslmode=require"
Write-Host "  DB_USERNAME = $dbUser"
