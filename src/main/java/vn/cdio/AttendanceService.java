package vn.cdio;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.sql.PreparedStatement;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

@Service
public class AttendanceService {
    private final JdbcTemplate db;
    private final PasswordEncoder passwords;
    private final QrTokenService tokens;
    private final Clock clock;
    private final int absenceThreshold;

    public AttendanceService(JdbcTemplate db, PasswordEncoder passwords, QrTokenService tokens,
                             Clock clock, @Value("${app.absence-threshold:20}") int absenceThreshold) {
        this.db = db;
        this.passwords = passwords;
        this.tokens = tokens;
        this.clock = clock;
        this.absenceThreshold = absenceThreshold;
    }

    public record Actor(long id, String username, String fullName, String role) {
        public boolean admin() { return role.equals("ADMIN"); }
        public boolean student() { return role.equals("STUDENT"); }
    }

    public Actor actor(String username) {
        return db.query("SELECT id, username, full_name, role FROM app_user WHERE username=? AND enabled=TRUE",
            (rs, row) -> new Actor(rs.getLong("id"), rs.getString("username"), rs.getString("full_name"), rs.getString("role")),
            username).stream().findFirst().orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "Tài khoản không còn hoạt động."));
    }

    public OffsetDateTime now() { return OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC); }

    public List<Map<String, Object>> users() {
        return db.queryForList("SELECT id,username,full_name,role,enabled FROM app_user ORDER BY id");
    }

    public long createUser(Requests.UserInput input) {
        validatePassword(input.password());
        return insert("INSERT INTO app_user(username,password,full_name,role) VALUES (?,?,?,?)",
            input.username(), passwords.encode(input.password()), input.fullName(), input.role());
    }

    @Transactional
    public void updateUser(Actor actor, long id, Requests.UserUpdate input) {
        if (actor.id() == id && !input.enabled()) throw ApiException.badRequest("Bạn không thể khóa tài khoản đang sử dụng.");
        requireUpdated(db.update("UPDATE app_user SET full_name=?,enabled=? WHERE id=?", input.fullName(), input.enabled(), id));
    }

    public void resetPassword(long id, String password) {
        validatePassword(password);
        requireUpdated(db.update("UPDATE app_user SET password=? WHERE id=?", passwords.encode(password), id));
    }

    public void changePassword(Actor actor, Requests.PasswordChange input) {
        String old = db.queryForObject("SELECT password FROM app_user WHERE id=?", String.class, actor.id());
        if (!passwords.matches(input.currentPassword(), old)) throw ApiException.badRequest("Mật khẩu hiện tại chưa đúng.");
        resetPassword(actor.id(), input.newPassword());
    }

    public void deleteUser(Actor actor, long id) {
        if (actor.id() == id) throw ApiException.badRequest("Bạn không thể xóa tài khoản đang sử dụng.");
        requireUpdated(db.update("DELETE FROM app_user WHERE id=?", id));
    }

    public List<Map<String, Object>> subjects() { return db.queryForList("SELECT * FROM subject ORDER BY code"); }
    public long createSubject(Requests.SubjectInput input) {
        return insert("INSERT INTO subject(code,name) VALUES (?,?)", input.code(), input.name());
    }
    public void updateSubject(long id, Requests.SubjectInput input) {
        requireUpdated(db.update("UPDATE subject SET code=?,name=? WHERE id=?", input.code(), input.name(), id));
    }
    public void deleteSubject(long id) { requireUpdated(db.update("DELETE FROM subject WHERE id=?", id)); }

    public List<Map<String, Object>> courses(Actor actor) {
        String sql = "SELECT c.*, s.name AS subject_name, u.full_name AS teacher_name, "
            + "(SELECT COUNT(*) FROM enrollment e WHERE e.course_id=c.id) AS student_count "
            + "FROM course c JOIN subject s ON s.id=c.subject_id JOIN app_user u ON u.id=c.teacher_id ";
        if (actor.admin()) return db.queryForList(sql + "ORDER BY c.code");
        if (actor.student()) return db.queryForList(sql + "WHERE c.id IN (SELECT course_id FROM enrollment WHERE student_id=?) ORDER BY c.code", actor.id());
        return db.queryForList(sql + "WHERE c.teacher_id=? ORDER BY c.code", actor.id());
    }

    public Map<String, Object> requireCourse(Actor actor, long id) {
        Map<String, Object> course = one("SELECT * FROM course WHERE id=?", id);
        if (actor.admin()) return course;
        if (actor.student()) {
            if (count("SELECT COUNT(*) FROM enrollment WHERE course_id=? AND student_id=?", id, actor.id()) > 0) return course;
        } else if (number(course, "teacher_id") == actor.id()) return course;
        throw new ApiException(HttpStatus.FORBIDDEN, "Bạn không có quyền truy cập lớp này.");
    }

    public long createCourse(Actor actor, Requests.CourseInput input) {
        requireTeacher(input.teacherId());
        if (!actor.admin() && input.teacherId() != actor.id()) throw new ApiException(HttpStatus.FORBIDDEN, "Chỉ được tạo lớp do bạn phụ trách.");
        return insert("INSERT INTO course(code,name,subject_id,teacher_id) VALUES (?,?,?,?)",
            input.code(), input.name(), input.subjectId(), input.teacherId());
    }

    public void updateCourse(Actor actor, long id, Requests.CourseInput input) {
        requireCourse(actor, id);
        requireTeacher(input.teacherId());
        if (!actor.admin() && input.teacherId() != actor.id()) throw new ApiException(HttpStatus.FORBIDDEN, "Chỉ quản trị viên được chuyển giảng viên.");
        requireUpdated(db.update("UPDATE course SET code=?,name=?,subject_id=?,teacher_id=? WHERE id=?",
            input.code(), input.name(), input.subjectId(), input.teacherId(), id));
    }

    public void deleteCourse(Actor actor, long id) {
        requireCourse(actor, id);
        requireUpdated(db.update("DELETE FROM course WHERE id=?", id));
    }

    public List<Map<String, Object>> roster(Actor actor, long courseId) {
        requireCourse(actor, courseId);
        return db.queryForList("SELECT u.id,u.username,u.full_name FROM enrollment e JOIN app_user u ON u.id=e.student_id WHERE e.course_id=? ORDER BY u.username", courseId);
    }

    public List<Map<String, Object>> studentOptions() {
        return db.queryForList("SELECT id,username,full_name FROM app_user WHERE role='STUDENT' AND enabled=TRUE ORDER BY username");
    }

    @Transactional
    public void enroll(Actor actor, long courseId, long studentId) {
        requireCourse(actor, courseId);
        lockRoster(courseId);
        if (count("SELECT COUNT(*) FROM app_user WHERE id=? AND role='STUDENT' AND enabled=TRUE", studentId) == 0)
            throw ApiException.badRequest("Tài khoản sinh viên không hợp lệ.");
        db.update("INSERT INTO enrollment(course_id,student_id) VALUES (?,?)", courseId, studentId);
    }

    @Transactional
    public void unenroll(Actor actor, long courseId, long studentId) {
        requireCourse(actor, courseId);
        lockRoster(courseId);
        requireUpdated(db.update("DELETE FROM enrollment WHERE course_id=? AND student_id=?", courseId, studentId));
    }

    // Freeze the roster after the first session begins so historical absence rates stay meaningful.
    private void lockRoster(long courseId) {
        one("SELECT id FROM course WHERE id=? FOR UPDATE", courseId);
        if (count("SELECT COUNT(*) FROM class_session WHERE course_id=? AND starts_at<=?", courseId, now()) > 0)
            throw ApiException.badRequest("Danh sách lớp đã khóa sau khi buổi đầu tiên bắt đầu. Hãy tạo lớp mới khi thay đổi danh sách.");
    }

    public List<Map<String, Object>> sessions(Actor actor, long courseId) {
        requireCourse(actor, courseId);
        return db.queryForList("SELECT s.*, (SELECT COUNT(*) FROM attendance a WHERE a.session_id=s.id) AS attendance_count FROM class_session s WHERE course_id=? ORDER BY starts_at DESC", courseId);
    }

    @Transactional
    public long createSession(Actor actor, Requests.SessionInput input) {
        requireCourse(actor, input.courseId());
        one("SELECT id FROM course WHERE id=? FOR UPDATE", input.courseId());
        if (!input.endsAt().isAfter(input.startsAt()) || !input.endsAt().isAfter(now()))
            throw ApiException.badRequest("Giờ kết thúc phải sau giờ bắt đầu và thời điểm hiện tại.");
        if (java.time.Duration.between(input.startsAt(), input.endsAt()).compareTo(java.time.Duration.ofHours(24)) > 0)
            throw ApiException.badRequest("Một buổi học tối đa 24 giờ.");
        return insert("INSERT INTO class_session(course_id,title,starts_at,ends_at) VALUES (?,?,?,?)",
            input.courseId(), input.title(), input.startsAt(), input.endsAt());
    }

    public Map<String, Object> session(Actor actor, long id) {
        Map<String, Object> session = one("SELECT s.*,c.name AS course_name,c.code AS course_code FROM class_session s JOIN course c ON c.id=s.course_id WHERE s.id=?", id);
        requireCourse(actor, number(session, "course_id"));
        return session;
    }

    @Transactional
    public void closeSession(Actor actor, long id) {
        session(actor, id);
        db.update("UPDATE class_session SET closed=TRUE WHERE id=?", id);
    }

    public QrTokenService.Token token(Actor actor, long id) {
        Map<String, Object> session = session(actor, id);
        requireOpen(session);
        return tokens.create(id);
    }

    public List<Map<String, Object>> attendance(Actor actor, long id) {
        session(actor, id);
        return db.queryForList("SELECT a.id,a.checked_at,u.username,u.full_name FROM attendance a JOIN app_user u ON u.id=a.student_id WHERE a.session_id=? ORDER BY a.checked_at", id);
    }

    @Transactional
    public Map<String, Object> checkIn(Actor actor, String token) {
        if (!actor.student()) throw new ApiException(HttpStatus.FORBIDDEN, "Chức năng dành cho sinh viên.");
        long id = tokens.verify(token);
        // Serialize check-in with manual/automatic closure, and recheck expiry after waiting for the lock.
        Map<String, Object> session = one("SELECT * FROM class_session WHERE id=? FOR UPDATE", id);
        tokens.verify(token);
        requireOpen(session);
        if (count("SELECT COUNT(*) FROM enrollment WHERE course_id=? AND student_id=?", number(session, "course_id"), actor.id()) == 0)
            throw new ApiException(HttpStatus.FORBIDDEN, "Bạn không thuộc danh sách lớp này.");
        db.update("INSERT INTO attendance(session_id,student_id,checked_at) VALUES (?,?,?)", id, actor.id(), now());
        return Map.of("message", "Điểm danh thành công", "sessionId", id, "title", session.get("title"), "checkedAt", now());
    }

    public List<Map<String, Object>> history(Actor actor) {
        return db.queryForList("SELECT a.checked_at,s.title,c.code AS course_code,c.name AS course_name FROM attendance a JOIN class_session s ON s.id=a.session_id JOIN course c ON c.id=s.course_id WHERE a.student_id=? ORDER BY a.checked_at DESC", actor.id());
    }

    public List<Map<String, Object>> report(Actor actor, long courseId) {
        requireCourse(actor, courseId);
        String sql = "SELECT u.id,u.username,u.full_name, "
            + "(SELECT COUNT(*) FROM class_session s WHERE s.course_id=e.course_id AND (s.closed=TRUE OR s.ends_at<=?)) AS total, "
            + "(SELECT COUNT(*) FROM attendance a JOIN class_session s ON s.id=a.session_id WHERE s.course_id=e.course_id AND a.student_id=u.id AND (s.closed=TRUE OR s.ends_at<=?)) AS present "
            + "FROM enrollment e JOIN app_user u ON u.id=e.student_id WHERE e.course_id=? ";
        List<Map<String, Object>> rows = actor.student()
            ? db.queryForList(sql + "AND u.id=? ORDER BY u.username", now(), now(), courseId, actor.id())
            : db.queryForList(sql + "ORDER BY u.username", now(), now(), courseId);
        for (Map<String, Object> row : rows) {
            long total = number(row, "total"), present = number(row, "present");
            long absent = total - present;
            double percent = total == 0 ? 0 : Math.round(absent * 1000.0 / total) / 10.0;
            row.put("absent", absent);
            row.put("absence_percent", percent);
            row.put("warning", total > 0 && percent > absenceThreshold);
        }
        return rows;
    }

    public Map<String, Object> summary(Actor actor) {
        List<Map<String, Object>> courses = courses(actor);
        return Map.of("courses", courses.size(), "role", actor.role(), "serverTime", now(), "absenceThreshold", absenceThreshold);
    }

    @Scheduled(fixedDelay = 15000)
    public void closeExpiredSessions() {
        db.update("UPDATE class_session SET closed=TRUE WHERE closed=FALSE AND ends_at<=?", now());
    }

    private void requireTeacher(long id) {
        if (count("SELECT COUNT(*) FROM app_user WHERE id=? AND role='TEACHER' AND enabled=TRUE", id) == 0)
            throw ApiException.badRequest("Chọn một giảng viên đang hoạt động.");
    }

    private void requireOpen(Map<String, Object> session) {
        OffsetDateTime start = timestamp(session.get("starts_at"));
        OffsetDateTime end = timestamp(session.get("ends_at"));
        if (Boolean.TRUE.equals(session.get("closed")) || !now().isBefore(end))
            throw ApiException.badRequest("Buổi điểm danh đã đóng.");
        if (now().isBefore(start)) throw ApiException.badRequest("Buổi điểm danh chưa bắt đầu.");
    }

    private Map<String, Object> one(String sql, Object... args) {
        return db.queryForList(sql, args).stream().findFirst()
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Không tìm thấy dữ liệu."));
    }

    private long count(String sql, Object... args) { return db.queryForObject(sql, Long.class, args); }
    public static long number(Map<String, Object> row, String column) { return ((Number) row.get(column)).longValue(); }

    private OffsetDateTime timestamp(Object value) {
        if (value instanceof OffsetDateTime date) return date;
        if (value instanceof java.sql.Timestamp date) return date.toInstant().atOffset(ZoneOffset.UTC);
        throw new IllegalStateException("Unsupported database timestamp type");
    }

    private void validatePassword(String password) {
        if (password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72)
            throw ApiException.badRequest("Mật khẩu tối đa 72 byte UTF-8. Hãy dùng mật khẩu ngắn hơn.");
    }

    private long insert(String sql, Object... args) {
        KeyHolder key = new GeneratedKeyHolder();
        db.update(connection -> {
            PreparedStatement statement = connection.prepareStatement(sql, new String[]{"id"});
            for (int i = 0; i < args.length; i++) statement.setObject(i + 1, args[i]);
            return statement;
        }, key);
        return key.getKey().longValue();
    }

    private void requireUpdated(int rows) {
        if (rows == 0) throw new ApiException(HttpStatus.NOT_FOUND, "Không tìm thấy dữ liệu.");
    }
}
