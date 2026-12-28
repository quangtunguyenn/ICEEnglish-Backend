package com.ice.iceenglish.modules.submissions.service;

import com.ice.iceenglish.modules.submissions.dto.SubmitExamRequest;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ReportedPartTimesTest {

    private static final LocalDateTime START = LocalDateTime.of(2026, 12, 28, 20, 0);
    private final UUID part = UUID.randomUUID();

    private Map<UUID, Integer> read(SubmitExamRequest.PartTimeLogDto... logs) {
        SubmitExamRequest request = new SubmitExamRequest();
        request.setPartLogs(List.of(logs));
        return ReportedPartTimes.read(request, Set.of(part), START, START.plusMinutes(10));
    }

    private static SubmitExamRequest.PartTimeLogDto log(UUID id, Integer seconds) {
        SubmitExamRequest.PartTimeLogDto log = new SubmitExamRequest.PartTimeLogDto();
        log.setPartId(id);
        log.setTimeSpentSeconds(seconds);
        return log;
    }

    @Test
    void ignoresUnknownPartsAndImpossibleValues() {
        assertEquals(Map.of(), read(log(UUID.randomUUID(), 5), log(part, -1), log(part, null), log(null, 3)));
        assertEquals(Map.of(part, 600), read(log(part, 99999)));
        assertEquals(Map.of(), ReportedPartTimes.read(new SubmitExamRequest(), Set.of(part), START, START));
    }

    @Test
    void onlyEverLowersTheServerMeasurement() {
        assertEquals(20, ReportedPartTimes.lower(26464, 20));
        assertEquals(60, ReportedPartTimes.lower(60, 9000));
        assertEquals(60, ReportedPartTimes.lower(60, null));
        assertEquals(20, ReportedPartTimes.lower(null, 20));
        assertNull(ReportedPartTimes.lower(null, null));
    }
}
