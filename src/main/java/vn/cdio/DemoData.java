package vn.cdio;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import java.time.OffsetDateTime;

@Component
public class DemoData implements ApplicationRunner {
    private final JdbcTemplate db;
    private final PasswordEncoder passwords;
    private final boolean demo;
    private final String adminPassword;

    public DemoData(JdbcTemplate db, PasswordEncoder passwords, @Value("${app.demo-data}") boolean demo,
                    @Value("${app.admin-password}") String adminPassword) {
        this.db = db;
        this.passwords = passwords;
        this.demo = demo;
        this.adminPassword = adminPassword;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (db.queryForObject("SELECT COUNT(*) FROM app_user", Long.class) > 0) return;
        if (!demo && (adminPassword.length() < 12 || adminPassword.length() > 72))
            throw new IllegalStateException("Lần chạy đầu cần ADMIN_PASSWORD từ 12 đến 72 ký tự.");
        addUser("admin", demo ? "Admin@12345" : adminPassword, "Quản trị viên", "ADMIN");
        if (!demo) return;
        addUser("giangvien", "Teacher@12345", "Giảng viên CDIO", "TEACHER");
        for (int i = 1; i <= 30; i++) {
            addUser("sv%02d".formatted(i), "Student@12345", "Sinh viên %02d".formatted(i), "STUDENT");
        }
        db.update("INSERT INTO subject(code,name) VALUES ('CDIO','Đồ án CDIO')");
        long subject = db.queryForObject("SELECT id FROM subject WHERE code='CDIO'", Long.class);
        long teacher = db.queryForObject("SELECT id FROM app_user WHERE username='giangvien'", Long.class);
        db.update("INSERT INTO course(code,name,subject_id,teacher_id) VALUES ('CDIO-01','Lớp Đồ án CDIO',?,?)", subject, teacher);
        long course = db.queryForObject("SELECT id FROM course WHERE code='CDIO-01'", Long.class);
        db.update("INSERT INTO enrollment(course_id,student_id) SELECT ?,id FROM app_user WHERE role='STUDENT'", course);
        db.update("INSERT INTO class_session(course_id,title,starts_at,ends_at) VALUES (?,?,?,?)", course,
            "Buổi trải nghiệm điểm danh QR", OffsetDateTime.now().minusMinutes(1), OffsetDateTime.now().plusHours(2));
    }

    private void addUser(String username, String password, String name, String role) {
        db.update("INSERT INTO app_user(username,password,full_name,role) VALUES (?,?,?,?)", username, passwords.encode(password), name, role);
    }
}
