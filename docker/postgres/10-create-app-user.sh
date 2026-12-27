#!/bin/sh
set -eu

psql \
  --username "$POSTGRES_USER" \
  --dbname "$POSTGRES_DB" \
  --set=ON_ERROR_STOP=1 \
  --set=app_username="$DB_USERNAME" \
  --set=app_password="$DB_PASSWORD" \
  --set=database="$POSTGRES_DB" <<'SQL'
SELECT format('CREATE ROLE %I LOGIN PASSWORD %L', :'app_username', :'app_password')
WHERE NOT EXISTS (
    SELECT 1 FROM pg_roles WHERE rolname = :'app_username'
)
\gexec

GRANT CONNECT ON DATABASE :"database" TO :"app_username";
-- Flyway chạy bằng chính role này khi ứng dụng khởi động: cần tạo bảng mới và phải là chủ các bảng cũ mới ALTER được.
GRANT USAGE, CREATE ON SCHEMA public TO :"app_username";
SELECT format('ALTER TABLE %I.%I OWNER TO %I', n.nspname, c.relname, :'app_username')
FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
WHERE n.nspname = 'public' AND c.relkind IN ('r', 'p', 'v', 'm', 'S')
  -- Sequence của một cột tự đổi chủ theo bảng, đổi riêng sẽ báo lỗi.
  AND NOT (c.relkind = 'S' AND EXISTS (
      SELECT 1 FROM pg_depend d WHERE d.classid = 'pg_class'::regclass AND d.objid = c.oid AND d.deptype IN ('a', 'i')))
  AND pg_get_userbyid(c.relowner) <> :'app_username'
\gexec
SQL
