package vn.cdio;

import com.google.zxing.*;
import com.google.zxing.client.j2se.BufferedImageLuminanceSource;
import com.google.zxing.client.j2se.MatrixToImageWriter;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeWriter;
import jakarta.validation.Valid;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static vn.cdio.Requests.*;

@RestController
@RequestMapping("/api")
public class ApiController {
    private final AttendanceService service;
    private final String publicUrl;

    public ApiController(AttendanceService service, @Value("${app.public-url}") String publicUrl) {
        this.service = service;
        this.publicUrl = publicUrl.replaceAll("/+$", "");
        URI uri = URI.create(this.publicUrl);
        if (!Set.of("http", "https").contains(uri.getScheme()) || uri.getHost() == null)
            throw new IllegalArgumentException("PUBLIC_URL cần là URL http/https hợp lệ.");
    }

    private AttendanceService.Actor actor(Authentication auth) { return service.actor(auth.getName()); }
    @GetMapping("/me") Object me(Authentication auth) { return actor(auth); }
    @GetMapping("/summary") Object summary(Authentication auth) { return service.summary(actor(auth)); }
    @PostMapping("/password") void password(Authentication auth, @Valid @RequestBody PasswordChange input) { service.changePassword(actor(auth), input); }
    @GetMapping("/subjects") Object subjects(Authentication auth) { actor(auth); return service.subjects(); }
    @GetMapping("/courses") Object courses(Authentication auth) { return service.courses(actor(auth)); }
    @GetMapping("/courses/{id}/sessions") Object sessions(Authentication auth, @PathVariable long id) { return service.sessions(actor(auth), id); }
    @GetMapping("/courses/{id}/report") Object report(Authentication auth, @PathVariable long id) { return service.report(actor(auth), id); }
    @GetMapping("/history") Object history(Authentication auth) { return service.history(actor(auth)); }

    @GetMapping("/admin/users") Object users(Authentication auth) { actor(auth); return service.users(); }
    @PostMapping("/admin/users") Object createUser(Authentication auth, @Valid @RequestBody UserInput input) { actor(auth); return Map.of("id", service.createUser(input)); }
    @PutMapping("/admin/users/{id}") void updateUser(Authentication auth, @PathVariable long id, @Valid @RequestBody UserUpdate input) { service.updateUser(actor(auth), id, input); }
    @PostMapping("/admin/users/{id}/password") void resetPassword(Authentication auth, @PathVariable long id, @Valid @RequestBody PasswordReset input) { actor(auth); service.resetPassword(id, input.password()); }
    @DeleteMapping("/admin/users/{id}") void deleteUser(Authentication auth, @PathVariable long id) { service.deleteUser(actor(auth), id); }
    @PostMapping("/admin/subjects") Object createSubject(Authentication auth, @Valid @RequestBody SubjectInput input) { actor(auth); return Map.of("id", service.createSubject(input)); }
    @PutMapping("/admin/subjects/{id}") void updateSubject(Authentication auth, @PathVariable long id, @Valid @RequestBody SubjectInput input) { actor(auth); service.updateSubject(id, input); }
    @DeleteMapping("/admin/subjects/{id}") void deleteSubject(Authentication auth, @PathVariable long id) { actor(auth); service.deleteSubject(id); }

    @PostMapping("/manage/courses") Object createCourse(Authentication auth, @Valid @RequestBody CourseInput input) { return Map.of("id", service.createCourse(actor(auth), input)); }
    @PutMapping("/manage/courses/{id}") void updateCourse(Authentication auth, @PathVariable long id, @Valid @RequestBody CourseInput input) { service.updateCourse(actor(auth), id, input); }
    @DeleteMapping("/manage/courses/{id}") void deleteCourse(Authentication auth, @PathVariable long id) { service.deleteCourse(actor(auth), id); }
    @GetMapping("/manage/students") Object students(Authentication auth) { actor(auth); return service.studentOptions(); }
    @GetMapping("/manage/courses/{id}/roster") Object roster(Authentication auth, @PathVariable long id) { return service.roster(actor(auth), id); }
    @PostMapping("/manage/courses/{id}/enrollments") void enroll(Authentication auth, @PathVariable long id, @Valid @RequestBody EnrollmentInput input) { service.enroll(actor(auth), id, input.studentId()); }
    @DeleteMapping("/manage/courses/{id}/enrollments/{studentId}") void unenroll(Authentication auth, @PathVariable long id, @PathVariable long studentId) { service.unenroll(actor(auth), id, studentId); }
    @PostMapping("/manage/sessions") Object createSession(Authentication auth, @Valid @RequestBody SessionInput input) { return Map.of("id", service.createSession(actor(auth), input)); }
    @PostMapping("/manage/sessions/{id}/close") void closeSession(Authentication auth, @PathVariable long id) { service.closeSession(actor(auth), id); }
    @GetMapping("/manage/sessions/{id}") Object session(Authentication auth, @PathVariable long id) { return service.session(actor(auth), id); }
    @GetMapping("/manage/sessions/{id}/attendance") Object attendance(Authentication auth, @PathVariable long id) { return service.attendance(actor(auth), id); }

    @GetMapping("/manage/sessions/{id}/qr") Object qr(Authentication auth, @PathVariable long id) throws Exception {
        QrTokenService.Token token = service.token(actor(auth), id);
        String url = publicUrl + "/scan?token=" + URLEncoder.encode(token.value(), StandardCharsets.UTF_8);
        ByteArrayOutputStream image = new ByteArrayOutputStream();
        MatrixToImageWriter.writeToStream(new QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, 480, 480), "PNG", image);
        return Map.of("image", "data:image/png;base64," + Base64.getEncoder().encodeToString(image.toByteArray()),
            "expiresAt", token.expiresAt(), "serverTime", service.now().toEpochSecond(), "url", url);
    }

    @PostMapping("/check-in") Object checkIn(Authentication auth, @Valid @RequestBody CheckInInput input) {
        return service.checkIn(actor(auth), extractToken(input.token()));
    }

    @PostMapping(value = "/qr/decode", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    Object decode(Authentication auth, @RequestParam MultipartFile image) throws Exception {
        actor(auth);
        if (image.isEmpty()) throw ApiException.badRequest("Ảnh trống.");
        // Inspect dimensions before decoding to bound memory for uploaded images.
        try (ImageInputStream stream = ImageIO.createImageInputStream(image.getInputStream())) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) throw ApiException.badRequest("Hãy chọn ảnh PNG hoặc JPEG.");
            ImageReader reader = readers.next();
            BufferedImage bitmap;
            try {
                reader.setInput(stream);
                if ((long) reader.getWidth(0) * reader.getHeight(0) > 12_000_000)
                    throw ApiException.badRequest("Ảnh quá lớn. Chọn ảnh dưới 12 megapixel.");
                bitmap = reader.read(0);
            } finally { reader.dispose(); }
            try {
                Result result = decodeQr(bitmap);
                return Map.of("token", extractToken(result.getText()));
            } catch (NotFoundException ex) {
                throw ApiException.badRequest("Chưa tìm thấy mã QR trong ảnh.");
            }
        }
    }

    private Result decodeQr(BufferedImage image) throws NotFoundException {
        BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(new BufferedImageLuminanceSource(image)));
        Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
        hints.put(DecodeHintType.POSSIBLE_FORMATS, List.of(BarcodeFormat.QR_CODE));
        hints.put(DecodeHintType.TRY_HARDER, true);
        try {
            return new MultiFormatReader().decode(bitmap, hints);
        } catch (NotFoundException ex) {
            // Screenshots and exported QR images can be decoded directly without perspective detection.
            hints.put(DecodeHintType.PURE_BARCODE, true);
            return new MultiFormatReader().decode(bitmap, hints);
        }
    }

    private String extractToken(String value) {
        if (!value.startsWith("https://") && !value.startsWith("http://")) return value.trim();
        try {
            URI uri = URI.create(value);
            if (!"/scan".equals(uri.getPath()) || uri.getRawQuery() == null) throw ApiException.badRequest("Liên kết QR không hợp lệ.");
            for (String part : uri.getRawQuery().split("&")) {
                if (part.startsWith("token=")) return URLDecoder.decode(part.substring(6), StandardCharsets.UTF_8);
            }
        } catch (IllegalArgumentException ex) { throw ApiException.badRequest("Liên kết QR không hợp lệ."); }
        throw ApiException.badRequest("Liên kết không chứa mã điểm danh.");
    }

    @GetMapping("/manage/courses/{id}/export") ResponseEntity<byte[]> export(Authentication auth, @PathVariable long id) throws Exception {
        List<Map<String, Object>> report = service.report(actor(auth), id);
        try (Workbook book = new XSSFWorkbook(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            Sheet sheet = book.createSheet("Chuyên cần");
            String[] headers = {"Tài khoản", "Họ tên", "Tổng buổi đã đóng", "Có mặt", "Vắng", "% vắng", "Cảnh báo"};
            Row header = sheet.createRow(0);
            CellStyle style = book.createCellStyle();
            Font font = book.createFont(); font.setBold(true); style.setFont(font);
            style.setFillForegroundColor(IndexedColors.LIGHT_CORNFLOWER_BLUE.getIndex()); style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            for (int i = 0; i < headers.length; i++) { Cell cell = header.createCell(i); cell.setCellValue(headers[i]); cell.setCellStyle(style); }
            int rowIndex = 1;
            for (Map<String, Object> record : report) {
                Row row = sheet.createRow(rowIndex++);
                row.createCell(0).setCellValue(record.get("username").toString());
                row.createCell(1).setCellValue(record.get("full_name").toString());
                row.createCell(2).setCellValue(AttendanceService.number(record, "total"));
                row.createCell(3).setCellValue(AttendanceService.number(record, "present"));
                row.createCell(4).setCellValue(AttendanceService.number(record, "absent"));
                row.createCell(5).setCellValue(((Number) record.get("absence_percent")).doubleValue());
                row.createCell(6).setCellValue(Boolean.TRUE.equals(record.get("warning")) ? "Vượt ngưỡng" : "");
            }
            sheet.createFreezePane(0, 1);
            sheet.setAutoFilter(new org.apache.poi.ss.util.CellRangeAddress(0, Math.max(0, rowIndex - 1), 0, 6));
            for (int i = 0; i < headers.length; i++) sheet.setColumnWidth(i, (i == 1 ? 30 : 23) * 256);
            book.write(output);
            return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=attendance-" + id + ".xlsx")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")).body(output.toByteArray());
        }
    }
}
