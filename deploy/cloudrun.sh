#!/usr/bin/env bash
# Triển khai backend lên Google Cloud Run. Chạy từ thư mục gốc repo, sau khi: gcloud auth login
#   PROJECT_ID=... DB_URL='jdbc:postgresql://HOST/DB?sslmode=require' DB_USERNAME=... bash deploy/cloudrun.sh
set -euo pipefail
: "${PROJECT_ID:?Thiếu PROJECT_ID}" "${DB_URL:?Thiếu DB_URL}" "${DB_USERNAME:?Thiếu DB_USERNAME}"
REGION="${REGION:-asia-southeast1}"
SERVICE="${SERVICE:-iceenglish-api}"
CORS="${CORS:-https://iceenglish.vn,https://www.iceenglish.vn}"
g() { gcloud --project "$PROJECT_ID" --quiet "$@"; }

g services enable run.googleapis.com cloudbuild.googleapis.com artifactregistry.googleapis.com \
  secretmanager.googleapis.com cloudscheduler.googleapis.com

SA="iceenglish-run@${PROJECT_ID}.iam.gserviceaccount.com"
g iam service-accounts describe "$SA" >/dev/null 2>&1 ||
  g iam service-accounts create iceenglish-run --display-name "ICE English backend"

# Secret chỉ hỏi ở lần đầu, nhập ẩn, không nằm trong lịch sử lệnh hay cấu hình service.
ensure_secret() {
  local name="$1" prompt="$2" value
  if ! g secrets describe "$name" >/dev/null 2>&1; then
    read -rsp "$prompt: " value; echo
    if [ -z "$value" ] && [ "$name" = jwt-secret ]; then value="$(openssl rand -base64 48 | tr -d '\n')"; fi
    [ -n "$value" ] || { echo "$name không được để trống"; exit 1; }
    printf %s "$value" | g secrets create "$name" --replication-policy automatic --data-file -
  fi
  g secrets add-iam-policy-binding "$name" --member "serviceAccount:$SA" \
    --role roles/secretmanager.secretAccessor >/dev/null
}
ensure_secret db-password "Mật khẩu database Neon"
ensure_secret jwt-secret "JWT secret (Enter để tự tạo)"

# Tổ chức Google Cloud mới không tự cấp quyền build cho service account mặc định.
NUMBER="$(g projects describe "$PROJECT_ID" --format 'value(projectNumber)')"
g projects add-iam-policy-binding "$PROJECT_ID" --condition None --role roles/run.builder \
  --member "serviceAccount:${NUMBER}-compute@developer.gserviceaccount.com" >/dev/null

# --no-invoker-iam-check: mở API công khai mà không cần cấp quyền cho allUsers (thường bị chính sách tổ chức chặn);
# việc đăng nhập và phân quyền do chính ứng dụng kiểm tra.
# max-instances=1 là chốt chặn chi phí; min-instances=0 để không tính tiền khi vắng người.
g run deploy "$SERVICE" --source . --region "$REGION" --service-account "$SA" --no-invoker-iam-check \
  --cpu 1 --memory 1Gi --cpu-boost --cpu-throttling --min-instances 0 --max-instances 1 \
  --concurrency 200 --timeout 60 \
  --startup-probe "httpGet.path=/api/v1/ping,httpGet.port=8080,periodSeconds=2,failureThreshold=60,timeoutSeconds=2" \
  --set-env-vars "^|^SPRING_PROFILES_ACTIVE=prod,cloudrun|APP_CORS_ALLOWED_ORIGINS=${CORS}|DB_URL=${DB_URL}|DB_USERNAME=${DB_USERNAME}" \
  --set-secrets "DB_PASSWORD=db-password:latest,JWT_SECRET=jwt-secret:latest"

URL="$(g run services describe "$SERVICE" --region "$REGION" --format 'value(status.url)')"

# Giữ backend thức: ping không chạm database nên Neon vẫn tự ngủ được.
job=update; g scheduler jobs describe iceenglish-ping --location "$REGION" >/dev/null 2>&1 || job=create
g scheduler jobs "$job" http iceenglish-ping --location "$REGION" --schedule "*/5 * * * *" \
  --uri "$URL/api/v1/ping" --http-method GET --attempt-deadline 60s

# Chỉ giữ 2 bản image gần nhất để không vượt dung lượng Artifact Registry miễn phí.
policy="$(mktemp)"; trap 'rm -f "$policy"' EXIT
cat > "$policy" <<'JSON'
[{"name":"xoa-cu","action":{"type":"Delete"},"condition":{"olderThan":"1d"}},
 {"name":"giu-2","action":{"type":"Keep"},"mostRecentVersions":{"keepCount":2}}]
JSON
g artifacts repositories set-cleanup-policies cloud-run-source-deploy --location "$REGION" --policy "$policy" --no-dry-run

curl -fsS --max-time 60 "$URL/api/v1/ping" && echo
echo "Backend: $URL  (dùng làm VITE_API_BASE_URL trên Cloudflare Pages)"
