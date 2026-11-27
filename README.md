# Hệ thống điểm danh QR — CDIO

Ứng dụng Java 21 / Spring Boot với giao diện tiếng Việt cho quản trị viên, giảng viên và sinh viên. Triển khai theo kế hoạch Google Sheets 57 công việc đã cung cấp.

## Chạy trên máy

Cần JDK 21 và Maven 3.9 trở lên. Trong thư mục dự án chạy `mvn spring-boot:run`, hoặc chạy `./run-local.ps1` trong PowerShell. Mở http://localhost:8080.

Profile mặc định `local` sử dụng H2 lưu bền trong `data/`. Lần khởi động đầu tạo một môn, một lớp, một giảng viên, 30 sinh viên và một buổi điểm danh mở trong 2 giờ. Lần khởi động sau giữ dữ liệu cũ. Nếu buổi mẫu đã hết hạn, giảng viên tạo buổi mới.

| Vai trò | Tài khoản | Mật khẩu mẫu |
| --- | --- | --- |
| Quản trị viên | admin | Admin@12345 |
| Giảng viên | giangvien | Teacher@12345 |
| Sinh viên | sv01 đến sv30 | Student@12345 |

## Thử luồng điểm danh

1. Đăng nhập `giangvien`, mở lớp CDIO-01, chọn **Mở màn hình QR** ở buổi đang mở.
2. Mở cửa sổ riêng tư và đăng nhập `sv01`. Chọn **Quét mã QR**, bật camera hoặc chọn ảnh QR. Sau khi đọc mã, chọn **Xác nhận điểm danh**.
3. Nếu dùng cùng một máy, chụp ảnh màn hình QR rồi chọn ảnh ở cửa sổ sinh viên. QR thay đổi mỗi 20 giây, cần dùng ảnh hiện tại.
4. Màn hình giảng viên nhận danh sách điểm danh qua SSE. Gửi lại cùng lượt sẽ bị từ chối với HTTP 409.
5. Đóng buổi. Mở **Chuyên cần**, xem có mặt/vắng và xuất Excel.

Với điện thoại thật, đặt `PUBLIC_URL` là địa chỉ HTTPS điện thoại truy cập được. `localhost` trong QR chỉ phù hợp khi trình duyệt sinh viên và máy chủ chạy cùng một máy. Trình quét camera dùng `getUserMedia`, yêu cầu HTTPS hoặc localhost. Có thể dùng camera hệ điều hành để mở liên kết QR, đăng nhập tài khoản sinh viên rồi xác nhận. Ảnh camera được giải mã trên máy chủ, không lưu vào ổ đĩa.

## Chức năng

- Đăng nhập bằng phiên Spring Security, mã hóa mật khẩu BCrypt, CSRF cho yêu cầu thay đổi dữ liệu, đổi mật khẩu và đăng xuất.
- Quản trị tài khoản, khóa/mở khóa, đặt lại mật khẩu, quản lý môn học và lớp. Chỉ xóa dữ liệu chưa có ràng buộc liên quan.
- Giảng viên chỉ truy cập lớp do mình phụ trách. Sinh viên chỉ xem lớp đã ghi danh và báo cáo của chính mình.
- Quản lý danh sách lớp trước khi buổi đầu tiên bắt đầu. Danh sách được khóa sau đó để thống kê lịch sử giữ cùng tập sinh viên.
- Tạo buổi học theo giờ thiết bị, đóng thủ công và tự động đóng sau giờ kết thúc. Máy chủ kiểm tra giờ ở mỗi lượt gửi.
- QR chứa ID buổi và khe thời gian 20 giây, ký HMAC-SHA256. Mã bị sửa, hết hạn, sai buổi hoặc sinh viên ngoài lớp bị từ chối.
- Khóa hàng buổi học khi ghi nhận điểm danh để phối hợp với đóng buổi. Ràng buộc duy nhất `(session_id, student_id)` ngăn ghi trùng khi gửi đồng thời.
- Quét bằng camera, ảnh PNG/JPEG hoặc dán liên kết. Xem lịch sử cá nhân. Trình chiếu QR toàn màn hình, cập nhật số người qua SSE.
- Thống kê theo lớp/môn, chỉ tính buổi đã đóng/kết thúc. Cảnh báo vắng trên 20%. Xuất `.xlsx` bằng Apache POI.

QR động không xác nhận vị trí vật lý của sinh viên. Việc chuyển tiếp mã còn hiệu lực vẫn có thể xảy ra. Đây là giới hạn của phương án QR theo thời gian trong kế hoạch.

## Triển khai PostgreSQL và HTTPS

Copy `.env.example` thành `.env`, thay toàn bộ giá trị mẫu. Dùng khóa QR ngẫu nhiên ít nhất 32 byte và mật khẩu quản trị 12–72 ký tự. Chạy `docker compose up --build -d` trên máy có Docker. Cấu hình reverse proxy HTTPS trỏ tới `127.0.0.1:8080`, giữ kết nối SSE và tắt buffering cho đường dẫn `/api/manage/sessions/*/events`. Chỉ cho phép proxy tin cậy kết nối ứng dụng vì ứng dụng dùng forwarded headers.

Profile `prod` dùng `DB_URL`, `DB_USER`, `DB_PASSWORD`, `QR_SECRET`, `PUBLIC_URL`. Dữ liệu mẫu được tắt, cookie phiên yêu cầu HTTPS. `ADMIN_PASSWORD` tạo tài khoản `admin` khi cơ sở dữ liệu còn trống. Các lần sau dùng mật khẩu đang lưu trong cơ sở dữ liệu. Sau đăng nhập quản trị, tạo môn học, giảng viên, sinh viên, lớp, thêm danh sách sinh viên rồi tạo buổi.

Nếu chạy JAR trực tiếp, đặt các biến trên cùng `SPRING_PROFILES_ACTIVE=prod`, rồi chạy `java -jar target/qr-attendance-1.0.0.jar`. Sao lưu PostgreSQL bằng `pg_dump`, bảo quản khóa QR ở biến môi trường. Phiên đăng nhập hiện lưu trong bộ nhớ một tiến trình, nên triển khai một instance.

## Kiểm thử và đóng gói

- `mvn test` chạy kiểm thử chữ ký/thời hạn QR, đăng nhập, CSRF, phân quyền và giới hạn truy cập dữ liệu, tạo lớp/ghi danh/buổi học, giải mã ảnh QR, điểm danh, báo cáo Excel, tự đóng buổi và 20 lượt đồng thời cho cùng sinh viên.
- `mvn -DskipTests package` tạo `target/qr-attendance-1.0.0.jar`.
- Kiểm thử tích hợp mặc định dùng H2 tương thích PostgreSQL. Nếu Docker đang chạy, `PostgresIntegrationTest` chạy cùng bộ kiểm thử trên PostgreSQL 16 qua Testcontainers. Khi thiếu Docker, bộ PostgreSQL được đánh dấu bỏ qua. GitHub Actions chạy `mvn verify` trên Ubuntu có Docker.
- Cần kiểm chứng thêm trên PostgreSQL triển khai thực tế và thiết bị iOS/Android.

## Cấu trúc mã

`AttendanceService` quản lý nghiệp vụ và giao dịch JDBC. `QrTokenService` ký/kiểm tra QR. `ApiController` cung cấp API JSON và xuất Excel. `SecurityConfig` xử lý đăng nhập và bảo vệ các nhóm API. `LiveAttendance` cung cấp SSE. Giao diện Thymeleaf tải ứng dụng JavaScript thuần và CSS, các thư viện QR/Excel chạy trên máy chủ.

Các mốc khảo sát giảng viên, lấy số liệu lớp thật, triển khai tên miền/HTTPS thực tế, viết báo cáo và tập bảo vệ trong kế hoạch cần được thực hiện cùng nhóm và lớp chạy thử.
