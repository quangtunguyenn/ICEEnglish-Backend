package com.ice.iceenglish.modules.campaign;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public final class CampaignDtos {
    private CampaignDtos() {
    }

    /**
     * Có cả đáp án: trang hiện lời giải ngay khi học sinh chọn xong, kể cả lúc máy chủ chậm. Cuộc chơi đếm số bạn
     * tham gia chứ không đếm câu đúng nên xem trước đáp án cũng không lợi gì.
     */
    public record Round(int week, LocalDate opensOn, LocalDate countsUntil, String situation, String topic, String question,
            List<String> options, String answer, String explanation, String videoUrl, boolean aca, String winner) {
        static Round from(CampaignRound r) {
            return new Round(r.getWeek(), r.getOpensOn(), r.countsUntil(), r.getSituation(), r.getTopic(), r.getQuestion(),
                    List.of(r.getOptionA(), r.getOptionB(), r.getOptionC(), r.getOptionD()), r.getAnswer(),
                    r.getExplanation(), r.getVideoUrl(), r.isFromAca(), r.getWinner());
        }
    }

    public record SchoolCount(String school, long count) {
    }

    /** {@code current} trống khi chưa mở tuần nào; {@code nextOpensOn} chỉ lộ ngày, không lộ tình huống sắp tới. */
    public record View(boolean on, List<String> schools, String examId, Round current, boolean counting,
            List<SchoolCount> standings, long total, String resting, LocalDate nextOpensOn, List<Round> past) {
    }

    public record EntryRequest(Integer week, String device, String school, String choice) {
    }

    /** {@code counted} sai khi tuần đó đã khép lại. {@code position}: bạn thứ mấy của trường trong tuần. */
    public record Receipt(boolean counted, String school, long position, long schoolTotal, long total) {
    }

    public record IdeaRequest(Integer week, String device, String idea) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RoundRequest(Integer week, LocalDate opensOn, String situation, String topic, String question,
            List<String> options, String answer, String explanation, String videoUrl, Boolean aca, Boolean published,
            String winner) {
    }

    public record SchoolStats(String school, long count, long correct) {
    }

    public record Idea(String school, String idea, LocalDateTime createdAt) {
    }

    public record AdminRound(int week, LocalDate opensOn, LocalDate countsUntil, String situation, String topic,
            String question, List<String> options, String answer, String explanation, String videoUrl, boolean aca,
            boolean published, boolean complete, String winner, List<SchoolStats> schools, List<String> otherSchools,
            List<Idea> ideas) {
    }

    public record ImportResult(int added, int updated, int skipped) {
    }
}
