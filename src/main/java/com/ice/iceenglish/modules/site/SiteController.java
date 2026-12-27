package com.ice.iceenglish.modules.site;

import com.ice.iceenglish.core.security.RequestThrottle;
import com.ice.iceenglish.modules.site.SiteSettingsService.SaveRequest;
import com.ice.iceenglish.modules.site.SiteSettingsService.View;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class SiteController {

    private static final int EVENTS_PER_ADDRESS = 600;

    public record PhotoRequest(String dataUrl, String url) {
    }

    private final SiteSettingsService settings;
    private final EventCounter events;
    private final OverviewService overview;
    private final RequestThrottle throttle;

    @GetMapping("/site")
    public ResponseEntity<View> site() {
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofMinutes(1)).cachePublic())
                .body(settings.forVisitors());
    }

    @GetMapping("/site/teacher-photo")
    public ResponseEntity<byte[]> teacherPhoto() {
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofDays(30)).cachePublic())
                .contentType(MediaType.parseMediaType("image/webp")).body(settings.teacherPhoto());
    }

    /** Nhận tên các bước cách nhau bằng dấu phẩy, dạng chữ thuần để trình duyệt gửi được cả lúc đóng trang. */
    @PostMapping("/events")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void events(@RequestBody(required = false) String names, HttpServletRequest http) {
        if (names == null || names.length() > 500
                || !throttle.tryAcquire("events:" + RequestThrottle.clientAddress(http), EVENTS_PER_ADDRESS)) {
            return;
        }
        for (String name : names.split(",")) {
            events.countFromBrowser(name.trim());
        }
    }

    @GetMapping("/admin/site")
    @PreAuthorize("hasAnyAuthority('ADMIN','ROLE_ADMIN')")
    public View full() {
        return settings.current();
    }

    @PutMapping("/admin/site")
    @PreAuthorize("hasAnyAuthority('ADMIN','ROLE_ADMIN')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void save(@RequestBody SaveRequest request, Authentication authentication) {
        settings.save(request.info(), authentication.getName());
    }

    @PutMapping("/admin/site/teacher-photo")
    @PreAuthorize("hasAnyAuthority('ADMIN','ROLE_ADMIN')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void savePhoto(@RequestBody PhotoRequest request, Authentication authentication) {
        settings.saveTeacherPhoto(request.dataUrl(), request.url(), authentication.getName());
    }

    @GetMapping("/admin/overview")
    @PreAuthorize("hasAnyAuthority('ADMIN','ROLE_ADMIN')")
    public OverviewService.Overview overview(@RequestParam(defaultValue = "7") int days) {
        events.flush();
        return overview.overview(days);
    }
}
