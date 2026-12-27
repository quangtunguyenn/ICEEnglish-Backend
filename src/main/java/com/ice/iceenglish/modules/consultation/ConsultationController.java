package com.ice.iceenglish.modules.consultation;

import com.ice.iceenglish.modules.consultation.ConsultationDtos.CreateRequest;
import com.ice.iceenglish.modules.consultation.ConsultationDtos.Response;
import com.ice.iceenglish.modules.consultation.ConsultationDtos.StatusRequest;
import com.ice.iceenglish.core.security.RequestThrottle;
import com.ice.iceenglish.modules.site.EventCounter;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/consultation-requests")
@RequiredArgsConstructor
public class ConsultationController {
    // Nhiều học sinh có thể dùng chung một địa chỉ mạng (wifi trường, 4G) nên ngưỡng theo địa chỉ để rộng.
    private static final int MAX_PER_ADDRESS = 30;
    private static final int MAX_TOTAL = 300;

    private final ConsultationService service;
    private final LeadNotifier notifier;
    private final RequestThrottle throttle;
    private final EventCounter events;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Response create(@RequestBody CreateRequest request, HttpServletRequest http) {
        if (!throttle.tryAcquire("consultation:" + RequestThrottle.clientAddress(http), MAX_PER_ADDRESS)
                || !throttle.tryAcquire("consultation", MAX_TOTAL)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "Hệ thống đang nhận quá nhiều đăng ký. Vui lòng gọi trực tiếp cho ICE English.");
        }
        Response created = service.create(request);
        notifier.newLead(created);
        events.count("lead");
        return created;
    }

    @GetMapping
    @PreAuthorize("hasAnyAuthority('ADMIN','TEACHER','ROLE_ADMIN','ROLE_TEACHER')")
    public List<Response> list(@RequestParam(required = false) ConsultationStatus status,
                               @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                               LocalDate date) {
        return service.list(status, date);
    }

    @PatchMapping("/{id}/status")
    @PreAuthorize("hasAnyAuthority('ADMIN','TEACHER','ROLE_ADMIN','ROLE_TEACHER')")
    public Response updateStatus(@PathVariable UUID id, @RequestBody StatusRequest request) {
        return service.updateStatus(id, request);
    }
}
