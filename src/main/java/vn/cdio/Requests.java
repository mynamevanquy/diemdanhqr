package vn.cdio;

import jakarta.validation.constraints.*;
import java.time.OffsetDateTime;

public final class Requests {
    private Requests() {}

    public record UserInput(
        @NotBlank @Pattern(regexp = "[A-Za-z0-9._-]{3,80}") String username,
        @NotBlank @Size(min = 10, max = 72) String password,
        @NotBlank @Size(max = 150) String fullName,
        @NotBlank @Pattern(regexp = "ADMIN|TEACHER|STUDENT") String role) {}

    public record UserUpdate(@NotBlank @Size(max = 150) String fullName, boolean enabled) {}
    public record PasswordChange(@NotBlank String currentPassword,
                                 @NotBlank @Size(min = 10, max = 72) String newPassword) {}
    public record PasswordReset(@NotBlank @Size(min = 10, max = 72) String password) {}
    public record SubjectInput(@NotBlank @Size(max = 30) String code,
                               @NotBlank @Size(max = 150) String name) {}
    public record CourseInput(@NotBlank @Size(max = 40) String code,
                              @NotBlank @Size(max = 150) String name,
                              @Positive long subjectId, @Positive long teacherId) {}
    public record EnrollmentInput(@Positive long studentId) {}
    public record SessionInput(@Positive long courseId,
                               @NotBlank @Size(max = 150) String title,
                               @NotNull OffsetDateTime startsAt,
                               @NotNull OffsetDateTime endsAt) {}
    public record CheckInInput(@NotBlank @Size(max = 2000) String token) {}
}
