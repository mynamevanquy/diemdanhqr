package vn.cdio;

import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import jakarta.servlet.http.HttpSession;
import java.util.concurrent.CopyOnWriteArrayList;

@RestController
public class LiveAttendance {
    private final AttendanceService service;
    private final CopyOnWriteArrayList<Subscription> subscriptions = new CopyOnWriteArrayList<>();
    private record Subscription(String username, long sessionId, HttpSession httpSession, SseEmitter emitter) {}

    public LiveAttendance(AttendanceService service) { this.service = service; }

    @GetMapping(value = "/api/manage/sessions/{id}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter events(Authentication auth, @PathVariable long id, HttpSession httpSession) {
        service.session(service.actor(auth.getName()), id);
        SseEmitter emitter = new SseEmitter(25 * 60 * 1000L);
        Subscription subscription = new Subscription(auth.getName(), id, httpSession, emitter);
        subscriptions.add(subscription);
        emitter.onCompletion(() -> subscriptions.remove(subscription));
        emitter.onTimeout(() -> { subscriptions.remove(subscription); emitter.complete(); });
        emitter.onError(ex -> subscriptions.remove(subscription));
        return emitter;
    }

    @Scheduled(fixedDelay = 2500)
    void broadcast() {
        for (Subscription subscription : subscriptions) {
            try {
                if (subscription.httpSession().getAttribute("SPRING_SECURITY_CONTEXT") == null)
                    throw new IllegalStateException("Session ended");
                Object rows = service.attendance(service.actor(subscription.username()), subscription.sessionId());
                subscription.emitter().send(SseEmitter.event().name("attendance").data(rows));
            } catch (Exception ex) {
                subscriptions.remove(subscription);
                subscription.emitter().complete();
            }
        }
    }
}
