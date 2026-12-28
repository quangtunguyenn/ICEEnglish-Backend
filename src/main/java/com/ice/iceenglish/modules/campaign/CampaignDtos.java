package com.ice.iceenglish.modules.campaign;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class CampaignDtos {
    private CampaignDtos() {
    }

    /** {@code passage} trỏ tới một bài đọc trong {@link Content#passages()}; nhiều câu dùng chung một bài. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Question(String type, String text, List<String> options, String answer, String explanation, String passage) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Content(List<Question> questions, Map<String, String> passages) {
    }

    /**
     * Có cả đáp án: trang chấm ngay trên máy học sinh, kể cả lúc máy chủ chậm. Đua trường đếm số bạn chứ không
     * đếm câu đúng nên xem trước đáp án cũng không lợi gì.
     */
    public record Round(int week, LocalDate opensOn, LocalDateTime closesAt, String title, String topic, String source,
            int minutes, List<Question> questions, Map<String, String> passages, String inviteLine, String mainButton,
            LocalDateTime sessionAt, boolean hasExam, String videoUrl, String winner, Board board) {
        static Round from(CampaignRound r, Board board) {
            Content content = r.readContent();
            return new Round(r.getWeek(), r.getOpensOn(), r.closesAt(), r.getTitle(), r.getTopic(), r.getSource(),
                    r.getMinutes(), content.questions(), content.passages(), r.getInviteLine(), r.getMainButton(),
                    r.getSessionAt(), r.getExamId() != null, r.getVideoUrl(), r.getWinner(), board);
        }
    }

    public record PastRound(int week, LocalDate opensOn, String title, String topic, int questionCount, String winner) {
    }

    public record SchoolCount(String school, long count) {
    }

    /**
     * Bảng trường của một tập, đếm số bạn chứ không đếm điểm. {@code schools}: các trường đang đua, đông trước.
     * {@code others}: bạn học trường không nhận ra tên. {@code resting}: trường vừa thắng tập trước, có đếm mà không xếp hạng.
     */
    public record Board(List<SchoolCount> schools, long others, String resting, long restingCount, long total) {
    }

    /** {@code nextOpensOn} chỉ lộ ngày, không lộ tình huống sắp tới. */
    public record View(boolean on, List<String> schools, List<String> moreSchools, Round current, boolean counting,
            LocalDate nextOpensOn, LocalDateTime nextSessionAt, List<PastRound> past) {
    }

    public record EntryRequest(Integer week, String device, String school, String takesExam, String answers,
            Integer seconds, String classCode) {
    }

    /** {@code position}: bạn thứ mấy của trường trong tuần. */
    public record Receipt(boolean counted, String school, long position, ClassView classRoom, Board board) {
    }

    public record TeacherQuestionRequest(Integer week, String device, String question) {
    }

    public record ClassRequest(String school, String name, Integer week, String device) {
    }

    /** {@code place}: lớp đủ {@code goal} bạn thứ mấy trong tuần, trống khi chưa đủ. */
    public record ClassView(String code, String school, String name, long count, int goal, Integer place, int weeklyLimit) {
    }

    public record SeatRequest(String name, String phone, Boolean consent, String school, String source, String scoreNote) {
    }

    public record SeatView(UUID id, String name, int week, LocalDateTime sessionAt, String sessionUrl, UUID examId,
            String examTitle, Integer examMinutes, LocalDateTime examClosesAt, boolean examStarted, Integer examCorrect,
            Integer examTotal, LocalDate examOpensOn) {
    }

    /* ── Quản trị ── */

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RoundRequest(Integer week, LocalDate opensOn, String title, String topic, String source, Integer minutes,
            List<Question> questions, Map<String, String> passages, String inviteLine, String mainButton,
            LocalDateTime sessionAt, Boolean noSession, String sessionUrl, UUID examId, String videoUrl,
            Boolean published, String winner) {
    }

    /** {@code picks}: số bạn chọn A, B, C, D, bỏ trống. */
    public record QuestionStats(int number, String answer, List<Integer> picks, int wrong, int total) {
    }

    public record ClassStats(String code, String school, String name, long count, LocalDateTime reachedAt) {
    }

    public record TeacherQuestion(String school, String question, LocalDateTime createdAt) {
    }

    public record AdminRound(int week, LocalDate opensOn, LocalDateTime closesAt, String title, String topic, String source,
            int minutes, List<Question> questions, Map<String, String> passages, String inviteLine, String mainButton,
            LocalDateTime sessionAt, String sessionUrl, UUID examId, String videoUrl, boolean published, String winner) {
    }

    public record RoundStats(int week, List<SchoolCount> schools, List<SchoolCount> otherSchools, Map<String, Long> takesExam,
            List<QuestionStats> questions, List<ClassStats> classes, List<TeacherQuestion> teacherQuestions,
            List<QuestionStats> examQuestions) {
    }

    public record ImportResult(int added, int updated, int skipped) {
    }

    public record AdminSeat(UUID id, int week, String name, String phone, String school, String source, String scoreNote,
            LocalDateTime sessionAt, boolean attended, boolean examStarted, Integer examCorrect, Integer examTotal,
            LocalDateTime createdAt) {
    }

    public record AttendanceRequest(boolean attended) {
    }

    /** Một dòng của buổi họp số thứ Hai. */
    public record ReportRow(int week, LocalDate opensOn, String title, Integer views, long visits, long started, long scored,
            long classes, long seats, long attended, long students, String note) {
    }

    public record ReportNote(Integer views, String note) {
    }
}
