# Anta Sports Web Portal (React + Vite + Tailwind CSS)

Giao diện quản trị & vận hành sân thể thao cho cụm Microservices **Anta Sports**.

## Chạy môi trường phát triển (Dev)
```bash
npm install
npm run dev
```
Truy cập `http://localhost:5173/portal` (Vite tự động proxy `/api/v1` sang API Gateway tại `http://localhost:8080`).

## Build tích hợp vào API Gateway
```bash
npm run build
```
Thư mục `dist/` sẽ tự động được Maven (`api-gateway/pom.xml`) hoặc `api-gateway/Dockerfile` đóng gói vào JAR của API Gateway tại cổng `8080`.
