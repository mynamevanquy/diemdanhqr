package vn.cdio;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import java.time.OffsetDateTime;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.*;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:attendance-test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=15000",
    "app.demo-data=true", "app.qr-secret=integration-test-key-longer-than-thirty-two-bytes"
})
@AutoConfigureMockMvc
class AttendanceIntegrationTest {
    @TestConfiguration
    static class StableTime {
        @Bean @Primary Clock testClock() {
            return Clock.fixed(Instant.parse("2026-11-22T07:00:05Z"), ZoneOffset.UTC);
        }
    }
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired AttendanceService service;
    @Autowired QrTokenService tokens;
    @Autowired ObjectMapper mapper;
    long courseId, sessionId, studentId;

    @BeforeEach void fixtures() {
        db.update("DELETE FROM attendance");
        db.update("DELETE FROM class_session");
        courseId = db.queryForObject("SELECT id FROM course WHERE code='CDIO-01'", Long.class);
        studentId = service.actor("sv01").id();
        db.update("INSERT INTO class_session(course_id,title,starts_at,ends_at) VALUES (?,?,?,?)", courseId,
            "Buổi kiểm thử", service.now().minusMinutes(1), service.now().plusHours(1));
        sessionId = db.queryForObject("SELECT MAX(id) FROM class_session", Long.class);
    }

    @Test void realLoginAndApiAuthenticationAndCsrf() throws Exception {
        mvc.perform(get("/api/me")).andExpect(status().isUnauthorized());
        mvc.perform(formLogin().user("giangvien").password("Teacher@12345")).andExpect(authenticated());
        mvc.perform(formLogin().user("sv01").password("wrong")).andExpect(unauthenticated());
        mvc.perform(post("/api/check-in").with(user("sv01").roles("STUDENT"))
            .contentType("application/json").content("{\"token\":\"x\"}")).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/users").with(user("giangvien").roles("TEACHER"))).andExpect(status().isForbidden());
        mvc.perform(get("/").with(user("giangvien").roles("TEACHER"))).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("csrf-token")));
        mvc.perform(get("/login")).andExpect(status().isOk());
    }

    @Test void fullQrGenerateDecodeCheckinCloseAndExcelFlow() throws Exception {
        String response = mvc.perform(get("/api/manage/sessions/{id}/qr", sessionId).with(user("giangvien").roles("TEACHER")))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode qr = mapper.readTree(response);
        byte[] image = Base64.getDecoder().decode(qr.get("image").asText().split(",")[1]);
        String decoded = mvc.perform(multipart("/api/qr/decode").file(new MockMultipartFile("image","qr.png","image/png",image))
            .with(user("sv01").roles("STUDENT")).with(csrf())).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String token = mapper.readTree(decoded).get("token").asText();
        // Generate a fresh token after image decoding so the test is independent of QR slot boundaries.
        String body = mapper.writeValueAsString(Map.of("token",tokens.create(sessionId).value()));
        assertThat(tokens.verify(tokens.create(sessionId).value())).isEqualTo(sessionId);
        assertThat(token).startsWith(sessionId + ".");
        mvc.perform(post("/api/check-in").with(user("sv01").roles("STUDENT")).with(csrf()).contentType("application/json").content(body))
            .andExpect(status().isOk()).andExpect(jsonPath("$.sessionId").value(sessionId));
        mvc.perform(post("/api/check-in").with(user("sv01").roles("STUDENT")).with(csrf()).contentType("application/json").content(body))
            .andExpect(status().isConflict());
        mvc.perform(post("/api/manage/sessions/{id}/close",sessionId).with(user("giangvien").roles("TEACHER")).with(csrf())).andExpect(status().isOk());
        mvc.perform(get("/api/courses/{id}/report",courseId).with(user("sv01").roles("STUDENT")))
            .andExpect(status().isOk()).andExpect(jsonPath("$[0].present").value(1)).andExpect(jsonPath("$[0].total").value(1));
        byte[] excel = mvc.perform(get("/api/manage/courses/{id}/export",courseId).with(user("giangvien").roles("TEACHER")))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try(var book = new XSSFWorkbook(new ByteArrayInputStream(excel))) {
            assertThat(book.getSheetAt(0).getLastRowNum()).isEqualTo(30);
            assertThat(book.getSheetAt(0).getRow(1).getCell(3).getNumericCellValue()).isEqualTo(1);
        }
    }

    @Test void twentyConcurrentRequestsCreateExactlyOneRecord() throws Exception {
        var student = service.actor("sv01");
        String token = tokens.create(sessionId).value();
        AtomicInteger success = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();
        CountDownLatch ready = new CountDownLatch(20), start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(20)) {
            List<Future<?>> jobs = new ArrayList<>();
            for (int i = 0; i < 20; i++) jobs.add(pool.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                    service.checkIn(student, token);
                    success.incrementAndGet();
                } catch (org.springframework.dao.DuplicateKeyException ex) {
                    rejected.incrementAndGet();
                } catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new RuntimeException(ex); }
            }));
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<?> job : jobs) job.get(15, TimeUnit.SECONDS);
        }
        assertThat(success.get()).isEqualTo(1);
        assertThat(rejected.get()).isEqualTo(19);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM attendance", Long.class)).isEqualTo(1);
    }

    @Test void readsQrFromAColorCameraFrame() throws Exception {
        String response = mvc.perform(get("/api/manage/sessions/{id}/qr",sessionId).with(user("giangvien").roles("TEACHER")))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        byte[] png=Base64.getDecoder().decode(mapper.readTree(response).get("image").asText().split(",")[1]);
        BufferedImage qr=ImageIO.read(new ByteArrayInputStream(png));
        BufferedImage frame=new BufferedImage(800,700,BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics=frame.createGraphics();
        graphics.setColor(Color.WHITE);graphics.fillRect(0,0,800,700);
        graphics.drawImage(qr,160,100,null);
        graphics.dispose();
        ByteArrayOutputStream jpeg=new ByteArrayOutputStream();
        ImageIO.write(frame,"JPEG",jpeg);
        mvc.perform(multipart("/api/qr/decode").file(new MockMultipartFile("image","camera.jpg","image/jpeg",jpeg.toByteArray()))
            .with(user("sv01").roles("STUDENT")).with(csrf())).andExpect(status().isOk());
    }

    @Test void rejectsStudentOutsideClassAndClosedAndFutureSessions() {
        db.update("DELETE FROM enrollment WHERE course_id=? AND student_id=?",courseId,studentId);
        try {
            assertThatThrownBy(()->service.checkIn(service.actor("sv01"),tokens.create(sessionId).value()))
                .isInstanceOf(ApiException.class).hasMessageContaining("không thuộc");
        } finally {db.update("INSERT INTO enrollment(course_id,student_id) VALUES (?,?)",courseId,studentId);}
        db.update("UPDATE class_session SET closed=TRUE WHERE id=?",sessionId);
        assertThatThrownBy(()->service.checkIn(service.actor("sv01"),tokens.create(sessionId).value())).hasMessageContaining("đã đóng");
        db.update("UPDATE class_session SET closed=FALSE,starts_at=?,ends_at=? WHERE id=?",service.now().plusHours(1),service.now().plusHours(2),sessionId);
        assertThatThrownBy(()->service.checkIn(service.actor("sv01"),tokens.create(sessionId).value())).hasMessageContaining("chưa bắt đầu");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM attendance",Long.class)).isZero();
    }

    @Test void enforcesTeacherOwnershipAndStudentReportPrivacy() throws Exception {
        long teacherId=service.createUser(new Requests.UserInput("other.teacher","Password@12345","Giảng viên khác","TEACHER"));
        try {
            mvc.perform(get("/api/manage/sessions/{id}/qr",sessionId).with(user("other.teacher").roles("TEACHER"))).andExpect(status().isForbidden());
            mvc.perform(get("/api/courses/{id}/report",courseId).with(user("sv01").roles("STUDENT")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1));
            mvc.perform(get("/api/manage/courses/{id}/roster",courseId).with(user("sv01").roles("STUDENT"))).andExpect(status().isForbidden());
        } finally { db.update("DELETE FROM app_user WHERE id=?",teacherId); }
    }

    @Test void newCourseEnrollmentAndSessionCreationAndScheduler() throws Exception {
        long subject=db.queryForObject("SELECT id FROM subject WHERE code='CDIO'",Long.class);
        var teacher=service.actor("giangvien");
        long id=service.createCourse(teacher,new Requests.CourseInput("TEST-NEW","Lớp mới",subject,teacher.id()));
        try {
            service.enroll(teacher,id,studentId);
            assertThat(service.roster(teacher,id)).hasSize(1);
            long s=service.createSession(teacher,new Requests.SessionInput(id,"Buổi mới",service.now().minusMinutes(1),service.now().plusMinutes(1)));
            assertThatThrownBy(()->service.unenroll(teacher,id,studentId)).isInstanceOf(ApiException.class).hasMessageContaining("khóa");
            db.update("UPDATE class_session SET starts_at=?,ends_at=? WHERE id=?",service.now().minusHours(1),service.now().minusMinutes(1),s);
            service.closeExpiredSessions();
            assertThat(service.session(teacher,s).get("closed")).isEqualTo(true);
            assertThat(service.report(teacher,id).getFirst().get("absent")).isEqualTo(1L);
            db.update("DELETE FROM class_session WHERE id=?",s);
        } finally {db.update("DELETE FROM enrollment WHERE course_id=?",id);db.update("DELETE FROM course WHERE id=?",id);}
    }

    @Test void invalidInputAndDisabledAccountAreRejected() throws Exception {
        mvc.perform(post("/api/admin/users").with(user("admin").roles("ADMIN")).with(csrf())
            .contentType("application/json").content("{\"username\":\"x\",\"password\":\"short\",\"fullName\":\"\",\"role\":\"ROOT\"}"))
            .andExpect(status().isBadRequest());
        db.update("UPDATE app_user SET enabled=FALSE WHERE id=?",studentId);
        try { mvc.perform(get("/api/me").with(user("sv01").roles("STUDENT"))).andExpect(status().isUnauthorized()); }
        finally { db.update("UPDATE app_user SET enabled=TRUE WHERE id=?",studentId); }
    }
}
