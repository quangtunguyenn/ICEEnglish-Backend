package com.ice.iceenglish.modules.submissions.service;

import com.ice.iceenglish.modules.submissions.dto.SubmitExamRequest;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Thời gian làm từng phần do máy học sinh đo. Máy chủ chỉ biết lúc mở và lúc rời một phần, nên để trang mở rồi đi ngủ
 * vẫn bị tính là đang làm bài; máy học sinh thì biết lúc nào em rời trang. Số gửi lên chỉ được làm giảm số của máy
 * chủ, không bao giờ làm tăng.
 */
public final class ReportedPartTimes {

    private ReportedPartTimes() {
    }

    /** Các phần có số hợp lệ. Trống khi trình duyệt cũ không gửi. */
    public static Map<UUID, Integer> read(SubmitExamRequest request, Set<UUID> partIds,
            LocalDateTime startedAt, LocalDateTime submittedAt) {
        Map<UUID, Integer> times = new HashMap<>();
        if (request.getPartLogs() == null) {
            return times;
        }
        long longest = Math.max(0, Duration.between(startedAt, submittedAt).getSeconds());
        for (SubmitExamRequest.PartTimeLogDto log : request.getPartLogs()) {
            if (log == null || log.getPartId() == null || log.getTimeSpentSeconds() == null || log.getTimeSpentSeconds() < 0
                    || !partIds.contains(log.getPartId())) {
                continue;
            }
            times.put(log.getPartId(), (int) Math.min(longest, log.getTimeSpentSeconds()));
        }
        return times;
    }

    /** `measured` là số máy chủ đo được, null khi chưa ghi nhận lần mở phần nào. */
    public static Integer lower(Integer measured, Integer reported) {
        if (reported == null) {
            return measured;
        }
        return measured == null ? reported : Integer.valueOf(Math.min(measured, reported));
    }
}
