# Triển khai production (VPS + Docker Compose + Caddy)

Toàn bộ backend chạy trên 1 máy chủ Linux: **Caddy (HTTPS) → Backend → PostgreSQL + Redis + 2 dịch vụ AI**.
Frontend chạy trên Vercel và gọi API qua `https://<API_DOMAIN>`.

| Thành phần               | Image                                    | Ai build                                          |
| ------------------------ | ---------------------------------------- | ------------------------------------------------- |
| backend                  | `ghcr.io/tuanngo-02/be-auction-platform` | **CI không còn build** (xem ghi chú bên dưới)     |
| ai-image-service         | `ghcr.io/<owner>/ai-image-service`       | CI repo AI (`docker-publish.yml`) khi push `main` |
| ai-recommend-service     | `ghcr.io/<owner>/ai-recommend-service`   | CI repo AI khi push `main`                        |
| postgresql, redis, caddy | image chính thức trên Docker Hub         | —                                                 |

> Production hiện chạy trên AWS (xem `docs/aws-setup-guide.md`). CI của repo BE chỉ build image ARM64 vào Amazon ECR rồi deploy lên ECS,
> không còn đẩy image lên GHCR. Image `ghcr.io/tuanngo-02/be-auction-platform` dừng ở bản cuối cùng đã build; muốn dùng cách VPS này
> thì tự build và push: `./mvnw -ntp package -Pprod -DskipTests jib:build -Djib.to.image=ghcr.io/tuanngo-02/be-auction-platform:latest`.

## 1. Chuẩn bị

1. **VPS** Ubuntu 22.04/24.04, khuyến nghị ≥ 4 GB RAM (backend ~1 GB, recommend ~1.5 GB, Postgres/Redis/AI image ~1 GB).
   Cài Docker: `curl -fsSL https://get.docker.com | sh`.
2. **Domain**: tạo bản ghi `A` cho `api.<domain-của-bạn>` trỏ về IP máy chủ. Mở cổng 80 và 443 trên firewall.
3. **Image trên GHCR**: mặc định package GHCR là private. Chọn 1 trong 2:
   - Vào GitHub → Profile → Packages → từng package → _Package settings_ → _Change visibility_ → **Public**; hoặc
   - Đăng nhập trên máy chủ bằng Personal Access Token (classic) có quyền `read:packages`:
     `echo <TOKEN> | docker login ghcr.io -u <github-username> --password-stdin`

## 2. Chép file lên máy chủ

```bash
mkdir -p ~/auctionhub/ai-models && cd ~/auctionhub
# Chép 3 file trong thư mục này: docker-compose.prod.yml, Caddyfile, .env.example
scp docker-compose.prod.yml Caddyfile .env.example user@server:~/auctionhub/
# Model kiểm tra ảnh AI (không có trong Git/image), lấy từ ai-image-service/models/onnx:
scp legacy_xception_ai_detector.onnx preprocess_config.json user@server:~/auctionhub/ai-models/
```

## 3. Cấu hình `.env`

```bash
cp .env.example .env
openssl rand -base64 64 | tr -d '\n'   # -> JHIPSTER_SECURITY_AUTHENTICATION_JWT_BASE64_SECRET
openssl rand -hex 24                   # -> POSTGRES_PASSWORD
openssl rand -hex 24                   # -> REDIS_PASSWORD
nano .env
```

Bắt buộc: `API_DOMAIN`, `CORS_ALLOWED_ORIGINS`, `FRONTEND_URL`, `JHIPSTER_SECURITY_AUTHENTICATION_JWT_BASE64_SECRET`,
`POSTGRES_PASSWORD`, `REDIS_PASSWORD`, `SUPER_ADMIN_EMAIL`, `SUPER_ADMIN_PASSWORD`. Các mục mail, Cloudinary, SePay điền như khi chạy local.

**Tài khoản Super Admin:** dữ liệu khởi tạo của JHipster có sẵn `admin/admin` và `user/user`. Ở prod, khi backend khởi động:

- `admin` còn mật khẩu mặc định → đổi sang `SUPER_ADMIN_EMAIL` + `SUPER_ADMIN_PASSWORD` (từ 12 ký tự), đăng nhập bằng email đó.
  Thiếu cả hai biến thì tài khoản bị khóa; chỉ đặt 1 biến, email sai hoặc mật khẩu quá ngắn thì backend dừng và báo lỗi trong log.
- `user` còn mật khẩu mặc định → luôn bị khóa.
- Đã đổi xong thì các biến trên không còn tác dụng; có thể xóa `SUPER_ADMIN_PASSWORD` khỏi `.env`, đổi mật khẩu trong ứng dụng.
  Cổng thanh toán giả lập: `PAYMENT_SANDBOX_ENABLED=true` (bật) / `false` (tắt), sửa xong chạy lại `docker compose ... up -d`.

## 4. Khởi động

```bash
docker compose -f docker-compose.prod.yml pull
docker compose -f docker-compose.prod.yml up -d
docker compose -f docker-compose.prod.yml logs -f backend   # chờ "Application 'auctionSystem' is running!"
curl https://<API_DOMAIN>/management/health
```

Lần chạy đầu, Liquibase tự tạo toàn bộ bảng và dữ liệu khởi tạo trong database trống.

## 5. Kết nối frontend và SePay

- **Vercel** → Project → Settings → Environment Variables (Production):
  `VITE_APP_API_URL=https://<API_DOMAIN>/api`, rồi Redeploy. WebSocket tự dùng `wss://<API_DOMAIN>/ws`.
- **SePay** → Webhook URL: `https://<API_DOMAIN>/api/payment-gateway/sepay/webhook`, kiểu xác thực API Key = `SEPAY_WEBHOOK_API_KEY`.

## 6. Cập nhật phiên bản

Sau khi merge vào `main`, CI đẩy image mới lên GHCR. Trên máy chủ:

```bash
docker compose -f docker-compose.prod.yml pull
docker compose -f docker-compose.prod.yml up -d
docker image prune -f
```

Quay lui: đặt `BACKEND_TAG` / `AI_TAG` trong `.env` bằng mã commit (SHA) cũ rồi `up -d`.

## 7. Sao lưu

```bash
# Database
docker compose -f docker-compose.prod.yml exec -T postgresql \
  pg_dump -U auctionSystem auctionSystem | gzip > backup-$(date +%F).sql.gz
# Ảnh upload (volume auctionhub_uploads)
docker run --rm -v auctionhub_uploads:/data -v "$PWD":/backup busybox tar czf /backup/uploads-$(date +%F).tgz -C /data .
```

## Ghi chú

- Chỉ Caddy mở cổng ra ngoài; Postgres, Redis và các dịch vụ AI chỉ nằm trong mạng nội bộ của Docker.
- Caddy chặn `/management/*` (trừ `/management/health`) để không lộ metrics/cấu hình.
- Thứ tự đưa lên `main`: repo AI (`fix/ssrf-predict-url`, `ci/ghcr-publish`) → repo BE `dev` → repo FE `dev`.
