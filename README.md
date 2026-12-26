# SIA Backend

Backend service của hệ thống **Student Information Assistant**.

Backend được xây dựng bằng **Java + Spring Boot**, chịu trách nhiệm xử lý API,
nghiệp vụ hệ thống, xác thực/phân quyền, quản lý dữ liệu và giao tiếp với AI Service.

## Technology Stack

- Java 21
- Spring Boot
- Maven
- PostgreSQL
- MongoDB
- Redis
- WebSocket
- Docker

## Project Structure

```text
sia-backend/
├── .mvn/                       # Maven Wrapper
├── docker/                     # Cấu hình Docker cho Backend
├── docs/                       # Tài liệu API, WebSocket và convention
├── scripts/                    # Script build, migration, development
│
├── src/
│   ├── main/
│   │   ├── java/vn/hcmute/edu/sia/
│   │   │   ├── client/         # Client giao tiếp với AI service
│   │   │   ├── config/         # Cấu hình Spring, CORS, Redis, MongoDB,...
│   │   │   ├── controller/     # REST API Controller
│   │   │   ├── dto/            # Request/Response DTO
│   │   │   ├── entity/         # Entity PostgreSQL và MongoDB
│   │   │   ├── enums/          # Enum dùng trong hệ thống
│   │   │   ├── event/          # Domain/Application event
│   │   │   ├── exception/      # Exception và Global Exception Handler
│   │   │   ├── listener/       # Xử lý các event
│   │   │   ├── repository/     # Truy cập dữ liệu
│   │   │   ├── scheduler/      # Tác vụ định kỳ
│   │   │   ├── security/       # Authentication, Authorization, JWT,...
│   │   │   ├── service/        # Business logic
│   │   │   ├── util/           # Helper dùng chung
│   │   │   ├── validation/     # Validation phía server
│   │   │   ├── websocket/      # WebSocket/STOMP
│   │   │   └── SiaBackendApplication.java
│   │   │
│   │   └── resources/
│   │       ├── db/             # Migration/SQL
│   │       ├── static/         # Tài nguyên tĩnh
│   │       ├── templates/      # Email/OTP template
│   │       └── application.properties
│   │
│   └── test/                   # Unit test và integration test
│
├── .dockerignore
├── .gitignore
├── mvnw
├── mvnw.cmd
├── pom.xml
└── README.md
```

## Main Modules

Các module nghiệp vụ sẽ được tổ chức bên trong `service/` khi được triển khai.

Ví dụ:

```text
service/
├── auth/               # Đăng ký, đăng nhập, OTP, mật khẩu
├── account/            # Hồ sơ người dùng
├── chatbot/            # Điều phối yêu cầu Chatbot AI
├── conversation/       # Lịch sử hội thoại AI
├── advisorchat/        # Chat Sinh viên - Tư vấn viên
├── document/           # Quản lý tài liệu
├── documentrequest/    # Yêu cầu thêm/sửa/xóa tài liệu
├── category/           # Danh mục đào tạo
├── usermanagement/     # Quản lý người dùng
├── notification/       # Thông báo
├── storage/            # Lưu trữ file
└── redis/              # OTP, session, rate limit, presence,...
```

Các business service chính sử dụng mô hình:

```text
Controller
    ↓
Service Interface
    ↓
Service Implementation
    ↓
Repository
```

Ví dụ:

```text
service/auth/
├── AuthService.java
└── AuthServiceImpl.java
```

## Build

Compile project:

```bash
./mvnw compile
```

Windows:

```powershell
.\mvnw.cmd compile
```

Build JAR:

```bash
./mvnw clean package
```

File build được tạo trong:

```text
target/
```

## Run

Chạy bằng Maven:

```bash
./mvnw spring-boot:run
```

Hoặc chạy file JAR:

```bash
java -jar target/sia-backend-0.0.1-SNAPSHOT.jar
```

## Docker

Dockerfile nằm tại:

```text
docker/Dockerfile
```

Build Docker image:

```bash
docker build -f docker/Dockerfile -t sia-backend .
```

Run container:

```bash
docker run --name sia-backend-container -p 8080:8080 sia-backend
```

## Forgot Password API

Luồng quên mật khẩu là public và gồm 3 bước: gửi OTP, xác thực OTP để lấy reset token, sau đó đặt mật khẩu mới.

### Gui OTP quen mat khau

```http
POST /api/auth/forgot-password
Content-Type: application/json
```

```json
{
  "email": "student@example.com"
}
```

Response thanh cong:

```json
{
  "message": "Da gui ma OTP ve email neu ton tai.",
  "resendAvailableInSeconds": 60
}
```

Ghi chu: email khong ton tai van tra response chung de khong tiet lo thong tin tai khoan.

### Xac thuc OTP quen mat khau

```http
POST /api/auth/forgot-password/verify
Content-Type: application/json
```

```json
{
  "email": "student@example.com",
  "otp": "123456"
}
```

Response thanh cong:

```json
{
  "message": "OTP verified.",
  "resetToken": "reset-token"
}
```

Loi thuong gap: OTP sai/het han tra `400`; sai qua so lan cho phep tra `429` kem `lockRemainingSeconds`.

### Dat lai mat khau

```http
POST /api/auth/reset-password
Content-Type: application/json
```

```json
{
  "resetToken": "reset-token",
  "newPassword": "abc123",
  "confirmPassword": "abc123"
}
```

Response thanh cong:

```json
{
  "message": "Password has been reset. Please login again."
}
```

Loi thuong gap: reset token sai/het han, password khong dung policy, confirm password khong khop, hoac password moi trung password hien tai. Password moi can tu 6 den 72 ky tu va co it nhat 1 chu cai, 1 chu so.

## Tài liệu và xét duyệt (UC09, UC10)

| API | Quyền và dữ liệu gửi lên | Kết quả |
| --- | --- | --- |
| `POST /api/documents` | Tư vấn viên gửi multipart gồm `file` (PDF/DOCX tối đa 50 MB, tương đương 50.000.000 byte), `title`, `description`, `allowDownload` (mặc định `true`) | `201` tạo bản nháp `DRAFT / NOT_INDEXED` |
| `PUT /api/documents/{id}/draft` | Tư vấn viên sở hữu bản nháp chưa có yêu cầu chờ duyệt gửi JSON gồm `title`, `description`, `allowDownload` | `204` cập nhật bản nháp |
| `POST /api/document-requests/documents/{id}` | Tư vấn viên sở hữu bản nháp gửi yêu cầu ADD | `201` trả mã yêu cầu |
| `POST /api/document-requests/{requestId}/approve` | Quản trị viên duyệt ADD đang chờ | `204` chuyển tài liệu sang `DRAFT / PROCESSING` |

Trường `description` bắt buộc và có độ dài từ 1 đến 2.000 ký tự Unicode sau khi bỏ khoảng trắng hai đầu. Nếu mô tả không hợp lệ, cả bốn API trên đều trả `400`. Khi đó, yêu cầu `ADD` đang chờ duyệt vẫn giữ trạng thái `PENDING`.

Với cơ sở dữ liệu đang giới hạn 20 MiB, chạy [document-upload-size-limit.sql](src/main/resources/db/document-upload-size-limit.sql) một lần trước khi triển khai Backend. API trả `413` khi tệp vượt quá 50 MB.

API tải lên trả `409` với `code` là `DOCUMENT_DUPLICATE` nếu SHA-256 của tệp trùng với bất kỳ tài liệu nào trong hệ thống, kể cả tài liệu `ARCHIVED`.

## Ngữ cảnh chuyển tiếp AI

`UserMessage` lưu trực tiếp mã hội thoại nguồn, mã câu hỏi, mã câu trả lời AI và bản sao nội dung hỏi–đáp để đáp ứng UC08/QĐ08. Xóa nguồn AI không làm mất nội dung đã chuyển tiếp; thu hồi tin chuyển tiếp sẽ xóa cả bản sao này.

Các thuộc tính dùng `@Field("forwarded_context.…")` để giữ nguyên cấu trúc lồng trong MongoDB. Không cần lớp entity `ForwardedAiContext`, collection riêng hoặc migration dữ liệu. API vẫn trả `forwardedContext` qua `ForwardedAiContextResponse` để giữ tương thích Frontend. Test `ChatConcurrencyIntegrationTest` kiểm tra cấu trúc ghi mới, đọc dữ liệu cũ và thu hồi trên MongoDB thật.

## Xóa hội thoại tư vấn một phía (UC07)

`DELETE /api/chat/conversations/{conversationId}/for-me` dành cho Sinh viên hoặc Tư vấn viên tham gia hội thoại.

- Lần đầu bỏ qua `expectedClearedAt`. Những lần xóa tiếp theo gửi `?expectedClearedAt=<clearedAt>` theo mốc ISO 8601 của chính người dùng từ `GET /api/chat/conversations` hoặc `GET /api/chat/messages`.
- Khi thử lại, giữ nguyên tham số của lần gửi ban đầu. Nếu mốc đã thay đổi, Backend trả mốc hiện tại và giữ các tin mới. Mốc vượt quá giá trị đang lưu bị từ chối (`409`).
- Phản hồi `200` gồm `conversationId`, `partnerId`, `clearedAt`. Khi mốc thay đổi, các phiên của người xóa nhận cùng dữ liệu qua `/user/queue/conversation-cleared`.
- Chỉ hiển thị tin có `createdAt > clearedAt`, kể cả khi nhận sự kiện hoặc lịch sử đến muộn. Giữ mốc mới nhất của từng hội thoại. Xóa không đánh dấu đã đọc.
- `POST /api/chat/forwards` trả `201` khi đã lưu tin mới. Nếu Sinh viên vừa xóa hội thoại và tin thuộc phần lịch sử bị ẩn, phản hồi `201` không có nội dung. Tư vấn viên vẫn nhận được tin nếu mốc xóa của họ cho phép.
- Gửi lại cùng `clientMessageId` trả `200` nếu tin chuyển tiếp còn hiển thị, hoặc `409` nếu tin đã bị ẩn hay thu hồi. Không tự gửi lại với mã tin mới.

MongoDB lưu `student_cleared_at` và `advisor_cleared_at` trên hội thoại hiện có. Thiếu trường nghĩa là người đó chưa xóa. Không cần chuyển đổi dữ liệu cũ.

## Change Password API

Endpoint nay yeu cau dang nhap bang access token. Tai khoan co `mustChangePassword: true` (duoc tra ve trong response dang nhap) cung dung endpoint nay va cung cap mat khau hien tai.

```http
POST /api/auth/change-password
Authorization: Bearer <access-token>
Content-Type: application/json
```

```json
{
  "currentPassword": "temporary123",
  "newPassword": "newpass123",
  "confirmPassword": "newpass123"
}
```

Response thanh cong:

```json
{
  "message": "Password changed successfully."
}
```

Thanh cong se cap nhat password va dat `mustChangePassword` ve `false`. Mat khau moi phai tu 6 den 72 ky tu, co it nhat 1 chu cai va 1 chu so, khop voi mat khau xac nhan va khac mat khau hien tai.
