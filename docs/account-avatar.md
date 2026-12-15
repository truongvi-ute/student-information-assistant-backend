# Ảnh đại diện tài khoản · Backend #79

Phạm vi của UC-AUTH-05 trong issue này là xem, thay và xóa ảnh. Các trường hồ sơ khác giữ nguyên. Cả ba API yêu cầu Bearer token của tài khoản đang hoạt động và đã hoàn thành bước đổi mật khẩu bắt buộc nếu có.

| API | Đầu vào | Kết quả |
| --- | --- | --- |
| `PUT /api/users/me/avatar` | `multipart/form-data`, trường `file`. JPG, JPEG hoặc PNG tối đa 2 MiB (2.097.152 byte). | `204` khi lưu thành công. |
| `GET /api/users/{accountId}/avatar` | UUID từ `GET /api/users/me`, danh sách tư vấn, hội thoại hoặc quản lý người dùng. | `200` với dữ liệu nhị phân `image/jpeg` hoặc `image/png` và `Cache-Control: no-store`. |
| `DELETE /api/users/me/avatar` | Không có body. | `204` kể cả khi chưa có ảnh. |

## Quyền xem

- Mọi tài khoản được xem ảnh của mình. Chỉ chủ tài khoản được thay hoặc xóa ảnh. Backend lấy mã chủ ảnh từ phiên đăng nhập.
- Sinh viên được xem ảnh Tư vấn viên đang hoạt động thuộc phòng ban đang hoạt động (UC-CHAT-01).
- Tư vấn viên được xem ảnh Sinh viên đang hoạt động trong hội thoại còn hiển thị phía mình (UC-CHAT-02). Sau khi xóa hội thoại một phía, cần có tin nhắn còn hiển thị sau mốc xóa.
- Quản trị viên được xem ảnh Sinh viên và Tư vấn viên thuộc phạm vi quản lý, kể cả tài khoản đang bị khóa (UC-ADM-01).

## Xử lý kết quả trên Web #64

1. Khi mở hồ sơ, lấy ảnh bằng API có xác thực. Nếu tài khoản đã biết chưa có ảnh (`404`), hiển thị chữ cái từ họ tên (AC-AUTH-05.1).
2. Khi PUT trả `204`, lấy lại ảnh. Khi DELETE trả `204`, bỏ ảnh cũ và hiển thị chữ cái. Xóa dữ liệu ảnh tạm trên giao diện khi đổi tài khoản (AC-AUTH-05.2).
3. Hiển thị lỗi tại trường ảnh khi tệp rỗng, sai định dạng, hỏng hoặc vượt 2 MiB (`400`, hoặc `413` nếu vượt giới hạn multipart của máy chủ). Giữ ảnh đang hiển thị nếu cập nhật thất bại (AC-AUTH-05.3).
4. Xử lý `401` theo luồng đăng nhập và `403` theo quyền truy cập. `503` cho biết kho lưu trữ gặp lỗi, cần cho phép thử lại. Không coi lỗi này là đã xóa ảnh.

RustFS dùng một khóa `avatars/{accountId}` trong bucket hiện có. Backend kiểm tra nội dung trước khi ghi đè một lần, không xóa ảnh trước khi tải lên. Ảnh không đi qua kho tài liệu hay RAG. Không cần migration.
