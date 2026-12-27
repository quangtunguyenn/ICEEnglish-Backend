package com.ice.iceenglish.modules.campaign;

import com.ice.iceenglish.modules.campaign.CampaignDtos.*;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/campaign")
@PreAuthorize("hasAnyAuthority('ADMIN','ROLE_ADMIN')")
@RequiredArgsConstructor
public class CampaignAdminController {

    private final CampaignAdminService service;
    private final CampaignSeatService seats;

    @GetMapping("/rounds")
    public List<AdminRound> list() {
        return service.list();
    }

    @PutMapping("/rounds/{week}")
    public AdminRound save(@PathVariable int week, @RequestBody RoundRequest request) {
        return service.save(week, request);
    }

    @DeleteMapping("/rounds/{week}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable int week) {
        service.delete(week);
    }

    @GetMapping("/rounds/{week}/stats")
    public RoundStats stats(@PathVariable int week) {
        return service.stats(week);
    }

    @PostMapping("/import")
    public ImportResult importRounds(@RequestBody List<RoundRequest> request) {
        return service.importRounds(request);
    }

    @GetMapping("/report")
    public List<ReportRow> report() {
        return service.report();
    }

    @PatchMapping("/report/{week}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void note(@PathVariable int week, @RequestBody ReportNote request) {
        service.note(week, request);
    }

    @GetMapping("/seats")
    public List<AdminSeat> seats() {
        return seats.listForAdmin();
    }

    @PatchMapping("/seats/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void attendance(@PathVariable UUID id, @RequestBody AttendanceRequest request) {
        seats.attendance(id, request.attended());
    }

    @DeleteMapping("/seats/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@PathVariable UUID id) {
        seats.cancel(id);
    }
}
