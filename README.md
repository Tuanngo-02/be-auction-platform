# Auction Platform — Backend

> Backend cho nền tảng đấu giá trực tuyến (đồ án tốt nghiệp), xây dựng bằng **Spring Boot + JHipster 9.4.0**.

![Java](https://img.shields.io/badge/Java-21-orange?logo=openjdk)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.x-6DB33F?logo=springboot)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-336791?logo=postgresql&logoColor=white)
![Redis](https://img.shields.io/badge/Redis-DC382D?logo=redis&logoColor=white)
![JHipster](https://img.shields.io/badge/JHipster-9.4.0-3E8ACC)

Frontend nằm ở repo riêng: [`fe-auction-platform`](https://github.com/Tuanngo-02/fe-auction-platform).

## Mục lục

- [Video giới thiệu](#video-giới-thiệu)
- [Tính năng chính](#tính-năng-chính)
- [Công nghệ sử dụng](#công-nghệ-sử-dụng)
- [Cấu trúc thư mục](#cấu-trúc-thư-mục)
- [Yêu cầu hệ thống](#yêu-cầu-hệ-thống)
- [Cài đặt và chạy](#cài-đặt-và-chạy)
- [Cấu hình](#cấu-hình)
- [Tài liệu API](#tài-liệu-api)
- [Kiểm thử và chất lượng mã](#kiểm-thử-và-chất-lượng-mã)
- [Build và triển khai](#build-và-triển-khai)
- [Quy ước phát triển](#quy-ước-phát-triển)
- [Tài liệu tham khảo](#tài-liệu-tham-khảo)

## Video giới thiệu

https://github.com/user-attachments/assets/c7676b8a-dd2c-43ee-bf57-2f05fe0df0a7

## Tính năng chính

| Nhóm                      | Mô tả                                                                                                                                                            |
| ------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| **Xác thực & phân quyền** | Đăng ký, xác thực email bằng OTP, đăng nhập JWT, refresh token, quên/đặt lại mật khẩu, quản lý phiên đăng nhập, phân quyền theo vai trò (Bidder, Seller, Admin). |
| **Người dùng**            | Hồ sơ cá nhân, sổ địa chỉ, đổi mật khẩu, lịch sử hoạt động, đăng ký xác minh người bán.                                                                          |
| **Người bán**             | Quản lý sản phẩm và hình ảnh, tạo/gửi duyệt phiên đấu giá, quản lý đơn hàng, thống kê doanh thu.                                                                 |
| **Đấu giá**               | Danh sách và chi tiết phiên đấu giá công khai, đặt giá an toàn khi đồng thời, lịch sử bid, kết quả phiên.                                                        |
| **Đơn hàng & hậu mãi**    | Đánh giá đơn hàng, khiếu nại, yêu cầu hoàn tiền.                                                                                                                 |
| **Quản trị**              | Kiểm duyệt sản phẩm/phiên đấu giá (duyệt, tạm dừng, tiếp tục, hủy), xử lý khiếu nại và báo cáo, cảnh báo gian lận, thống kê tổng quan.                           |
| **Thông báo**             | Thông báo trong ứng dụng (đếm chưa đọc, đánh dấu đã đọc) và email.                                                                                               |
| **Tệp tin**               | Upload và phục vụ tệp (ảnh sản phẩm, minh chứng) lưu trên đĩa cục bộ.                                                                                            |

## Công nghệ sử dụng

- **Ngôn ngữ / framework:** Java 21, Spring Boot, Spring Security (OAuth2 Resource Server + JWT), Spring Data JPA, Hibernate
- **Cơ sở dữ liệu:** PostgreSQL, migration bằng Liquibase
- **Cache:** Redis
- **Mapping / validation:** MapStruct, Jakarta Validation
- **Email:** Spring Mail + Thymeleaf template
- **Tài liệu API:** springdoc-openapi (OpenAPI 3)
- **Build / công cụ:** Maven Wrapper, Node.js (Prettier, Husky, lint-staged), Checkstyle, SonarQube
- **Hạ tầng:** Docker, Docker Compose, GitHub Actions

## Cấu trúc thư mục

```text
be-auction-platform/
├── .ai/                      # Hợp đồng API, kế hoạch và tài liệu quy trình phát triển
│   └── API_CONTRACT.md       # Nguồn chuẩn hợp đồng API giữa BE và FE
├── .github/workflows/        # Pipeline CI/CD
├── docs/media/               # Video, hình ảnh dùng trong tài liệu
├── src/
│   ├── main/
│   │   ├── docker/           # Docker Compose: PostgreSQL, Redis, monitoring, Sonar...
│   │   ├── java/com/auction/system/
│   │   │   ├── config/       # Cấu hình Spring (security, cache, Jackson...)
│   │   │   ├── domain/       # Entity JPA và enum
│   │   │   ├── repository/   # Spring Data repository
│   │   │   ├── security/     # JWT, phân quyền, tiện ích bảo mật
│   │   │   ├── service/      # Nghiệp vụ, DTO và MapStruct mapper
│   │   │   └── web/rest/     # REST controller, xử lý lỗi, view model
│   │   └── resources/
│   │       ├── config/       # application*.yml, changelog Liquibase
│   │       ├── i18n/         # Thông điệp đa ngôn ngữ (vi)
│   │       └── templates/    # Template email
│   └── test/                 # Unit test và integration test
├── Dockerfile
├── pom.xml
└── package.json
```

Kiến trúc phân lớp: `domain` → `repository` → `service` (+ `dto`, `mapper`) → `web/rest`. REST API luôn trả DTO, không trả entity trực tiếp.

## Yêu cầu hệ thống

| Công cụ                 | Phiên bản                              |
| ----------------------- | -------------------------------------- |
| JDK                     | 21                                     |
| Node.js                 | 24.21+ (chỉ cần cho Prettier/Husky)    |
| Docker & Docker Compose | Bản mới nhất                           |
| PostgreSQL, Redis       | Chạy qua Docker Compose (xem bên dưới) |

## Cài đặt và chạy

1. **Clone repo**

   ```bash
   git clone https://github.com/Tuanngo-02/be-auction-platform.git
   cd be-auction-platform
   git checkout dev
   ```

2. **Tạo file môi trường**

   ```bash
   cp .env.example .env
   ```

   Điền `SPRING_MAIL_USERNAME` và `SPRING_MAIL_PASSWORD` (Gmail + App Password 16 ký tự) để gửi email OTP.

3. **Khởi động PostgreSQL và Redis**

   ```bash
   docker compose -f src/main/docker/services.yml up -d
   ```

4. **Cài công cụ Node (tùy chọn, để dùng Prettier và git hooks)**

   ```bash
   npm install
   ```

5. **Chạy ứng dụng ở profile `dev`**

   ```bash
   ./mvnw          # Windows: mvnw.cmd
   ```

   Ứng dụng chạy tại `http://localhost:8081`.

Dừng các service phụ trợ:

```bash
docker compose -f src/main/docker/services.yml down
```

## Cấu hình

| Biến / thuộc tính              | Mô tả                                          |
| ------------------------------ | ---------------------------------------------- |
| `SPRING_MAIL_USERNAME`         | Tài khoản Gmail gửi email OTP/thông báo        |
| `SPRING_MAIL_PASSWORD`         | App Password của Gmail                         |
| `SPRING_PROFILES_ACTIVE`       | Profile chạy (`dev`, `prod`, `api-docs`...)    |
| `application.file-storage.dir` | Thư mục lưu file upload (mặc định `./uploads`) |

Cấu hình chi tiết nằm trong `src/main/resources/config/application*.yml`. Không commit secret thật vào repo.

## Tài liệu API

- **Hợp đồng API (nguồn chuẩn cho FE):** [`.ai/API_CONTRACT.md`](.ai/API_CONTRACT.md)
- **OpenAPI:** bật profile `api-docs`, sau đó truy cập `http://localhost:8081/v3/api-docs`

Định dạng phản hồi chuẩn:

```json
{
  "statusCode": 200,
  "message": "Success",
  "data": {}
}
```

Các nhóm endpoint chính:

| Prefix                                         | Chức năng                                                 |
| ---------------------------------------------- | --------------------------------------------------------- |
| `/api/auth`                                    | Đăng ký, OTP, đăng nhập, refresh token, quên mật khẩu     |
| `/api/users/me`                                | Hồ sơ, địa chỉ, phiên đăng nhập, khiếu nại của người dùng |
| `/api/sellers`                                 | Hồ sơ người bán, xác minh người bán                       |
| `/api/seller/products`, `/api/seller/auctions` | Quản lý sản phẩm và phiên đấu giá của người bán           |
| `/api/seller/orders`, `/api/seller/statistics` | Đơn hàng và thống kê doanh thu                            |
| `/api/auctions`                                | Phiên đấu giá công khai, đặt giá, kết quả                 |
| `/api/orders/{orderId}/reviews`                | Đánh giá đơn hàng                                         |
| `/api/me/notifications`, `/api/me/refunds`     | Thông báo, hoàn tiền                                      |
| `/api/categories`, `/api/files`                | Danh mục, upload/tải tệp                                  |
| `/api/admin/**`                                | Kiểm duyệt, hỗ trợ, khiếu nại, gian lận, thống kê         |

## Kiểm thử và chất lượng mã

```bash
./mvnw -ntp verify                            # Chạy toàn bộ test
./mvnw -ntp test -Dtest=TenClassTest          # Chạy một class test
./mvnw -ntp checkstyle:check                  # Kiểm tra Checkstyle
npm run prettier:format                       # Định dạng mã
```

Phân tích SonarQube cục bộ:

```bash
docker compose -f src/main/docker/sonar.yml up -d
./mvnw -Pprod clean verify sonar:sonar
```

## Build và triển khai

**Đóng gói JAR production**

```bash
./mvnw -Pprod clean verify
java -jar target/*.jar
```

**Docker**

```bash
docker build -t auction-backend .
docker run -p 8080:8080 --env-file .env auction-backend
```

Image chạy với profile `prod` (Swagger tắt) và mở cổng `8080`. Cần Swagger khi chạy thử thì thêm `-e SPRING_PROFILES_ACTIVE=prod,api-docs`.

**CI/CD:** GitHub Actions ([`.github/workflows/ci-cd.yml`](.github/workflows/ci-cd.yml)) chạy Checkstyle, build và test khi push hoặc mở pull request vào `main`.

## Quy ước phát triển

- Mỗi thay đổi schema cần một changelog Liquibase mới trong `src/main/resources/config/liquibase/changelog/` và được include trong `master.xml`; không sửa changelog đã tồn tại.
- Phân quyền bằng `@PreAuthorize` / `AuthoritiesConstants`; kiểm tra quyền sở hữu tài nguyên ở tầng service.
- Tiền tệ dùng `BigDecimal`, thời gian dùng `Instant` (UTC).
- Logic đấu giá (đặt giá, đóng phiên) phải an toàn khi đồng thời và có test.
- Thay đổi API phải cập nhật [`.ai/API_CONTRACT.md`](.ai/API_CONTRACT.md) trong cùng task.
- Nhánh: `main` (ổn định) ← `dev` (tích hợp) ← `feature/*`, `fix/*`.

## Tài liệu tham khảo

- [JHipster 9.4.0 documentation](https://www.jhipster.tech/documentation-archive/v9.4.0)
- [Spring Boot Reference](https://docs.spring.io/spring-boot/reference/)
- [Liquibase](https://docs.liquibase.com/)
