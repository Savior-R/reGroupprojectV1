package com.shijiangtai.m9chat.api;

import com.shijiangtai.m9chat.application.NotificationApplicationService;
import com.shijiangtai.m9chat.application.view.NotificationListView;
import com.shijiangtai.m9chat.application.view.NotificationSummaryView;
import com.shijiangtai.shared.application.CurrentUserProvider;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** M9 notification center (docs/design/02 §4.8). */
@RestController
@RequestMapping("/api/v1/notifications")
public class NotificationController {

    private final NotificationApplicationService service;
    private final CurrentUserProvider currentUserProvider;

    public NotificationController(
            NotificationApplicationService service,
            CurrentUserProvider currentUserProvider) {
        this.service = service;
        this.currentUserProvider = currentUserProvider;
    }

    @GetMapping
    public NotificationListView list(@RequestParam(defaultValue = "30") int limit) {
        return service.list(currentUserProvider.require(), limit);
    }

    @GetMapping("/unread-count")
    public NotificationSummaryView unreadCount() {
        return service.unreadCount(currentUserProvider.require());
    }

    @PostMapping("/read-all")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void readAll() {
        service.markAllRead(currentUserProvider.require());
    }

    @PostMapping("/{notificationId}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void read(@PathVariable String notificationId) {
        service.markRead(currentUserProvider.require(), notificationId);
    }
}
