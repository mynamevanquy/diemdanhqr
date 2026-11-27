package vn.cdio;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import java.util.Map;

@RestControllerAdvice(assignableTypes = ApiController.class)
public class ApiErrors {
    private static final Logger log = LoggerFactory.getLogger(ApiErrors.class);

    @ExceptionHandler(ApiException.class)
    ResponseEntity<?> domain(ApiException ex) { return ResponseEntity.status(ex.status()).body(Map.of("message", ex.getMessage())); }

    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<?> conflict(DataIntegrityViolationException ex) {
        return ResponseEntity.status(409).body(Map.of("message", "Dữ liệu đã tồn tại, đã điểm danh hoặc đang được sử dụng. Kiểm tra lại trước khi thao tác."));
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class})
    ResponseEntity<?> validation(Exception ex) {
        String message = "Dữ liệu chưa hợp lệ. Kiểm tra các trường bắt buộc và định dạng ngày giờ.";
        if (ex instanceof MethodArgumentNotValidException validation) {
            message = "Kiểm tra trường " + validation.getBindingResult().getFieldErrors().getFirst().getField() + ".";
        }
        return ResponseEntity.badRequest().body(Map.of("message", message));
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<?> imageTooLarge() { return ResponseEntity.status(413).body(Map.of("message", "Ảnh tối đa 2 MB.")); }

    @ExceptionHandler(Exception.class)
    ResponseEntity<?> unexpected(Exception ex) {
        log.error("API request failed", ex);
        return ResponseEntity.status(500).body(Map.of("message", "Có lỗi xử lý. Vui lòng thử lại hoặc liên hệ quản trị viên."));
    }
}
