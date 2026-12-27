package com.ice.iceenglish.modules.study;

import com.ice.iceenglish.core.security.RequestThrottle;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class StudyController {

    private static final int SAVES_PER_ACCOUNT = 400;
    private static final int REPORTS_PER_ADDRESS = 120;

    private final StudyService service;
    private final RequestThrottle throttle;

    @GetMapping(value = "/account/study", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> all(Authentication authentication) {
        return json(HttpStatus.OK, service.all(authentication.getName()));
    }

    /** 200 {version} khi đã lưu; 409 {version, data} khi máy khác đã lưu bản mới hơn. */
    @PutMapping(value = "/account/study/{kind}", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> save(@PathVariable String kind, @RequestParam(defaultValue = "0") int base,
            @RequestBody String body, Authentication authentication) {
        if (!throttle.tryAcquire("study:" + authentication.getName(), SAVES_PER_ACCOUNT)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Lưu quá dồn dập, thử lại sau ít phút.");
        }
        StudyService.Saved saved = service.save(authentication.getName(), kind, base, body);
        return saved.conflict()
                ? json(HttpStatus.CONFLICT, "{\"version\":" + saved.version() + ",\"data\":" + saved.data() + "}")
                : json(HttpStatus.OK, "{\"version\":" + saved.version() + "}");
    }

    @PostMapping("/account/report-link")
    public Map<String, UUID> openReport(Authentication authentication) {
        return Map.of("token", service.openReport(authentication.getName()));
    }

    @DeleteMapping("/account/report-link")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void closeReport(Authentication authentication) {
        service.closeReport(authentication.getName());
    }

    @GetMapping(value = "/reports/{token}", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> report(@PathVariable UUID token, HttpServletRequest http) {
        if (!throttle.tryAcquire("report:" + RequestThrottle.clientAddress(http), REPORTS_PER_ADDRESS)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Bạn mở hơi nhanh, thử lại sau ít phút.");
        }
        return json(HttpStatus.OK, service.report(token));
    }

    private static ResponseEntity<String> json(HttpStatus status, String body) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_JSON).body(body);
    }
}
