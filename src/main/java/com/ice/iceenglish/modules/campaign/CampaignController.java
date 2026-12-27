package com.ice.iceenglish.modules.campaign;

import com.ice.iceenglish.core.security.RequestThrottle;
import com.ice.iceenglish.modules.campaign.CampaignDtos.AdminRound;
import com.ice.iceenglish.modules.campaign.CampaignDtos.EntryRequest;
import com.ice.iceenglish.modules.campaign.CampaignDtos.IdeaRequest;
import com.ice.iceenglish.modules.campaign.CampaignDtos.ImportResult;
import com.ice.iceenglish.modules.campaign.CampaignDtos.Receipt;
import com.ice.iceenglish.modules.campaign.CampaignDtos.RoundRequest;
import com.ice.iceenglish.modules.campaign.CampaignDtos.View;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.List;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class CampaignController {

    // Cả lớp có thể cùng giải qua một mạng wifi của trường nên ngưỡng để rộng.
    private static final int ENTRIES_PER_ADDRESS = 120;

    private final CampaignService service;
    private final RequestThrottle throttle;

    @GetMapping("/campaign")
    public ResponseEntity<View> view() {
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofSeconds(30)).cachePublic()).body(service.view());
    }

    @PostMapping("/campaign/entries")
    public Receipt answer(@RequestBody EntryRequest request, Authentication authentication, HttpServletRequest http) {
        limit(http);
        return service.answer(request, name(authentication));
    }

    @PostMapping("/campaign/ideas")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void suggest(@RequestBody IdeaRequest request, Authentication authentication, HttpServletRequest http) {
        limit(http);
        service.suggest(request, name(authentication));
    }

    @GetMapping("/admin/campaign/rounds")
    @PreAuthorize("hasAnyAuthority('ADMIN','ROLE_ADMIN')")
    public List<AdminRound> list() {
        return service.listForAdmin();
    }

    @PutMapping("/admin/campaign/rounds/{week}")
    @PreAuthorize("hasAnyAuthority('ADMIN','ROLE_ADMIN')")
    public AdminRound save(@PathVariable int week, @RequestBody RoundRequest request) {
        return service.save(week, request);
    }

    @PostMapping("/admin/campaign/import")
    @PreAuthorize("hasAnyAuthority('ADMIN','ROLE_ADMIN')")
    public ImportResult importRounds(@RequestBody List<RoundRequest> request) {
        return service.importRounds(request);
    }

    @DeleteMapping("/admin/campaign/rounds/{week}")
    @PreAuthorize("hasAnyAuthority('ADMIN','ROLE_ADMIN')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable int week) {
        service.delete(week);
    }

    private void limit(HttpServletRequest http) {
        if (!throttle.tryAcquire("campaign:" + RequestThrottle.clientAddress(http), ENTRIES_PER_ADDRESS)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "Mạng này vừa gửi khá nhiều lượt, đợi khoảng 10 phút rồi làm lại nhé.");
        }
    }

    private static String name(Authentication authentication) {
        return authentication == null ? null : authentication.getName();
    }
}
