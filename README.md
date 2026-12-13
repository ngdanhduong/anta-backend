# ANTA SPORTS PLATFORM — BACKEND MICROSERVICES & WEB PORTALS

Kho mã nguồn máy chủ và giao diện Web Quản trị / Chủ sân của nền tảng đặt sân thể thao **Anta Sports**, xây dựng theo kiến trúc **Spring Boot 4.1.2 / Java 21 / Spring Cloud 2025.1.4 Microservices** với mô hình **Database-per-Service**.

---

## 1. Kiến trúc & Cấu trúc thư mục

```text
backend/
├── service-registry/          # Netflix Eureka Server (cổng 8761) - Service Discovery local/Docker
├── api-gateway/               # API Gateway & BFF (cổng 8080) + đóng gói giao diện Web /portal/, /owner/, /admin/
├── auth-service/              # Xác thực, tài khoản, Google OAuth, OTP, phân quyền (cổng 8085, DB: anta_auth)
├── yard-service/              # Danh mục chi nhánh/sân, lịch trống, duyệt sân mới, Azure Blob (cổng 8081/8082, DB: anta_yard)
├── booking-service/           # Hold slot nguyên tử, đặt sân, OpenFeign gọi Yard/Auth (cổng 8083, DB: anta_booking)
├── payment-service/           # Payment intents, xác nhận thanh toán, hoàn tiền (cổng 8084, DB: anta_payment)
├── frontend/                  # Web Portals React 18 + Vite + Tailwind (/portal/, /owner/, /admin/) được build & bundle vào api-gateway
├── infra/
│   └── postgres-init-dbs.sql  # Script khởi tạo 4 PostgreSQL DB độc lập cho Docker Compose
├── scripts/
│   └── demo-cluster.ps1       # Khởi chạy cụm 7 tiến trình Microservices local (H2 file DB)
├── docker-compose.yml         # Chạy toàn bộ cụm PostgreSQL + 7 container Microservices
├── start-all-services.bat     # Khởi chạy nhanh 7 tiến trình JAR trên Windows
├── stop-all-services.bat      # Dừng nhanh các tiến trình Microservices
└── .github/workflows/
    └── docker-microservices.yml  # CI: chạy Maven test cho 6 service và build/push image lên GHCR
```

### Nguyên tắc tách biệt dữ liệu & giao tiếp liên dịch vụ
- **Database-per-Service:** Mỗi domain service sở hữu một database PostgreSQL riêng (`anta_auth`, `anta_yard`, `anta_booking`, `anta_payment`), không truy cập chéo bảng của service khác.
- **Giao tiếp nội bộ:** Qua REST/OpenFeign và các endpoint `/internal/**` được bảo vệ bằng header `X-Internal-Key` (so khớp constant-time với `INTERNAL_SERVICE_KEY`). `api-gateway` luôn gỡ bỏ mọi header `X-Internal-Key` đến từ bên ngoài.
- **Cân bằng tải & Service Discovery:**
  - Local / Docker Compose: dùng **Netflix Eureka (`service-registry:8761`)** + Spring Cloud LoadBalancer (`yard-service` chạy 2 instance `:8081`, `:8082` Round-Robin).
  - Production (Azure Container Apps): cấu hình tĩnh qua biến môi trường `SERVICE_AUTH_URL`, `SERVICE_YARD_URL`, `SERVICE_BOOKING_URL`, `SERVICE_PAYMENT_URL` với `EUREKA_ENABLED=false`.

---

## 2. Khởi chạy trên máy cục bộ (Local)

### Cách 1: Docker Compose (PostgreSQL 16 + 7 container Microservices)
```bash
cp .env.example .env
docker compose up -d --build
```
- **API Gateway & Web Portals:** `http://localhost:8080` (`/portal/`, `/owner/`, `/admin/`)
- **Eureka Dashboard:** `http://localhost:8761`

### Cách 2: Chạy trực tiếp bằng Maven / Java 21 (không cần Docker)
```powershell
# 1. Build React Web Portal (bắt buộc trước khi đóng gói api-gateway)
npm --prefix frontend ci
npm --prefix frontend run build

# 2. Build & test từng service
mvn -f service-registry/pom.xml clean package
mvn -f auth-service/pom.xml clean package
mvn -f yard-service/pom.xml clean package
mvn -f booking-service/pom.xml clean package
mvn -f payment-service/pom.xml clean package
mvn -f api-gateway/pom.xml clean package

# Hoặc khởi động nhanh cụm 7 tiến trình (dùng H2 file DB trong .anta-data/)
.\scripts\demo-cluster.ps1
```

### Phát triển giao diện Web (React + Vite HMR)
```powershell
npm --prefix frontend run dev   # http://localhost:5173 (proxy /api/v1 -> http://localhost:8080)
```

---

## 3. Các nhóm Endpoint chính qua API Gateway (`:8080`)

| Nhóm | Ví dụ Endpoint | Dịch vụ xử lý |
| :--- | :--- | :--- |
| **Gateway & Health** | `GET /api/v1/gateway/info`, `GET /api/v1/health/ready` | `api-gateway` / `yard-service` |
| **Auth & Users** | `POST /api/v1/public/auth/login`, `POST /api/v1/public/auth/social`, `GET /api/v1/users/me` | `auth-service` |
| **Catalog & Availability** | `GET /api/v1/public/branches`, `GET /api/v1/public/sports`, `GET /api/v1/yards/{id}/availability` | `yard-service` |
| **Booking & Hold** | `POST /api/v1/booking-holds`, `POST /api/v1/bookings`, `GET /api/v1/users/me/bookings` | `booking-service` |
| **Payments** | `POST /api/v1/payment-intents`, `POST /api/v1/bookings/{id}/cancel` | `payment-service` / `booking-service` |
| **Owner & Admin Portals** | `/api/v1/owner/**`, `/api/v1/admin/**`, `/portal/`, `/owner/`, `/admin/` | `api-gateway` (BFF) + 4 domain services |

---

## 4. Triển khai Production (Azure Container Apps)

- **Registry:** GitHub Container Registry (`ghcr.io/ngdanhduong/anta-backend:<service>-<sha>` và `<service>-latest`), tự động build & push qua [.github/workflows/docker-microservices.yml](.github/workflows/docker-microservices.yml).
- **Container Apps (`anta-rg`):**
  - `anta-api` (`api-gateway`, cổng `8080`, public HTTPS)
  - `anta-auth` (`auth-service`, cổng `8085`, DB `anta_auth`)
  - `anta-yard` (`yard-service`, cổng `8081`, DB `anta_yard`)
  - `anta-booking` (`booking-service`, cổng `8083`, DB `anta_booking`)
  - `anta-payment` (`payment-service`, cổng `8084`, DB `anta_payment`)
- **Bảo mật mặc định trên Production:**
  - `DEV_TOOLS_ENABLED=false` (mọi route `/api/v1/dev/**` và sandbox pay trả về `404 DEV_ENDPOINT_DISABLED`).
  - Mật khẩu băm bằng BCrypt; token ký HMAC-SHA256 và kiểm tra bằng `MessageDigest.isEqual`.
  - Chống đặt trùng slot (double-booking) nguyên tử bằng `TransactionTemplate` + `pg_advisory_xact_lock` + kiểm tra số dòng xóa hold.
