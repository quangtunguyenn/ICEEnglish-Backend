package com.ice.iceenglish.modules.campaign;

import com.ice.iceenglish.core.security.RequestThrottle;
import com.ice.iceenglish.modules.campaign.CampaignDtos.*;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/campaign")
@RequiredArgsConstructor
public class CampaignController {

    // Cả lớp có thể cùng làm qua một mạng wifi của trường nên ngưỡng để rộng.
    private static final int ENTRIES_PER_ADDRESS = 120;
    private static final int SEATS_PER_ADDRESS = 40;

    private final CampaignService service;
    private final CampaignSeatService seats;
    private final RequestThrottle throttle;

    @GetMapping
    public ResponseEntity<View> view() {
        return cached(30).body(service.view());
    }

    @GetMapping("/rounds/{week}")
    public ResponseEntity<Round> round(@PathVariable int week) {
        return cached(300).body(service.round(week));
    }

    @PostMapping("/entries")
    public Receipt answer(@RequestBody EntryRequest request, Authentication authentication, HttpServletRequest http) {
        limit("campaign", ENTRIES_PER_ADDRESS, http);
        return service.answer(request, name(authentication));
    }

    @PostMapping("/questions")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void askTeacher(@RequestBody TeacherQuestionRequest request, Authentication authentication, HttpServletRequest http) {
        limit("campaign", ENTRIES_PER_ADDRESS, http);
        service.askTeacher(request, name(authentication));
    }

    @PostMapping("/classes")
    public ClassView createClass(@RequestBody ClassRequest request, Authentication authentication, HttpServletRequest http) {
        limit("campaign", ENTRIES_PER_ADDRESS, http);
        return service.createClass(request, name(authentication));
    }

    @GetMapping("/classes/{code}")
    public ClassView classRoom(@PathVariable String code) {
        return service.classRoom(code);
    }

    @PostMapping("/seats")
    @ResponseStatus(HttpStatus.CREATED)
    public SeatView reserve(@RequestBody SeatRequest request, HttpServletRequest http) {
        limit("seat", SEATS_PER_ADDRESS, http);
        return seats.reserve(request);
    }

    @GetMapping("/seats/{id}")
    public SeatView seat(@PathVariable UUID id) {
        return seats.view(id);
    }

    @DeleteMapping("/seats/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@PathVariable UUID id) {
        seats.cancel(id);
    }

    private static ResponseEntity.BodyBuilder cached(int seconds) {
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofSeconds(seconds)).cachePublic());
    }

    private void limit(String action, int max, HttpServletRequest http) {
        if (!throttle.tryAcquire(action + ":" + RequestThrottle.clientAddress(http), max)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "Mạng này vừa gửi khá nhiều lượt, đợi khoảng 10 phút rồi làm lại nhé.");
        }
    }

    private static String name(Authentication authentication) {
        return authentication == null ? null : authentication.getName();
    }
}
