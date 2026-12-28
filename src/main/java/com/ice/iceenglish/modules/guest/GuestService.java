package com.ice.iceenglish.modules.guest;

import com.ice.iceenglish.modules.campaign.CampaignSeatService;
import com.ice.iceenglish.modules.exams.dto.ExamResponseDto;
import com.ice.iceenglish.modules.exams.dto.ExamSnapshot;
import com.ice.iceenglish.modules.exams.enums.ExamStatus;
import com.ice.iceenglish.modules.exams.enums.ExamType;
import com.ice.iceenglish.modules.exams.entity.Exam;
import com.ice.iceenglish.modules.exams.repository.ExamRepository;
import com.ice.iceenglish.modules.exams.service.ExamService;
import com.ice.iceenglish.modules.exams.service.ExamSnapshotService;
import com.ice.iceenglish.modules.learning.dto.VocabularyResponseDto;
import com.ice.iceenglish.modules.submissions.dto.ExamResultResponse;
import com.ice.iceenglish.modules.submissions.dto.AnswerUrlResponse;
import com.ice.iceenglish.modules.submissions.dto.StartExamResponse;
import com.ice.iceenglish.modules.submissions.dto.SubmitExamRequest;
import com.ice.iceenglish.modules.submissions.service.PartOrder;
import com.ice.iceenglish.modules.submissions.service.ReportedPartTimes;
import com.ice.iceenglish.modules.submissions.service.SubmissionService;
import com.ice.iceenglish.modules.videos.dto.VideoLearningContentResponse;
import com.ice.iceenglish.modules.videos.dto.HomeworkAnswersResponse;
import com.ice.iceenglish.modules.videos.service.VideoService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class GuestService {
    public record GuestVideo(UUID videoId, String title, String position, boolean accessible,
            String type, boolean hasVideo, boolean hasHomework, long vocabularyCount) {
    }

    public record GuestExam(UUID id, String title, ExamType mode, Integer durationMinutes,
            int totalQuestions, boolean accessible) {
    }

    private static final Duration SESSION_TTL = Duration.ofHours(24);
    private final ExamRepository examRepository;
    private final ExamSnapshotService snapshots;
    private final ExamService exams;
    private final VideoService videos;
    private final SubmissionService submissions;
    private final Clock clock;
    private final long graceSeconds;
    private final long maxAttemptsPerDay;
    private final GuestAttemptRepository attempts;
    private final CampaignSeatService seats;

    public GuestService(@Value("${app.exam.submit-grace-seconds:30}") long graceSeconds,
            @Value("${app.guest.max-attempts-per-day:20000}") long maxAttemptsPerDay,
            GuestAttemptRepository attempts, ExamRepository examRepository, ExamSnapshotService snapshots,
            ExamService exams, VideoService videos,
            SubmissionService submissions, Clock clock, CampaignSeatService seats) {
        this.seats = seats;
        this.graceSeconds = graceSeconds;
        this.maxAttemptsPerDay = maxAttemptsPerDay;
        this.attempts = attempts;
        this.examRepository = examRepository;
        this.snapshots = snapshots;
        this.exams = exams;
        this.videos = videos;
        this.submissions = submissions;
        this.clock = clock;
    }

    public List<GuestExam> listExams(ExamType mode) {
        if (mode != ExamType.GENERAL_EXAM && mode != ExamType.MOCK) {
            throw error(HttpStatus.BAD_REQUEST, "mode phải là GENERAL_EXAM hoặc MOCK.");
        }
        List<Exam> published = examRepository.findByStatusAndExamTypeOrderByCreatedAtDesc(
                ExamStatus.PUBLISHED, mode);
        if (published.isEmpty()) {
            return List.of();
        }
        List<UUID> examIds = published.stream().map(Exam::getId).toList();
        Map<UUID, Long> questionCounts = examRepository.findQuestionCountsByExamIds(examIds).stream()
                .collect(Collectors.toMap(
                        ExamRepository.ExamQuestionCount::getExamId,
                        ExamRepository.ExamQuestionCount::getTotalQuestions));
        return published.stream()
                .map(e -> new GuestExam(e.getId(), e.getTitle(), e.getExamType(),
                        e.getDurationMinutes(), Math.toIntExact(questionCounts.getOrDefault(e.getId(), 0L)),
                        e.isGuestAccessible()))
                .toList();
    }

    public List<GuestVideo> listVideos() {
        return videos.getAllGuestTitles().stream()
                .map(v -> new GuestVideo(v.videoId(), v.title(), v.position(), v.accessible(),
                        v.type(), v.hasVideo(), v.hasHomework(), v.vocabularyCount()))
                .toList();
    }

    public VideoLearningContentResponse learningContent(UUID id) {
        requireVideo(id);
        VideoLearningContentResponse content = videos.getLearningContent(id);
        return VideoLearningContentResponse.builder().videoId(content.getVideoId())
                .title(content.getTitle()).videoUrl(content.getVideoUrl())
                .documentUrl(content.getDocumentUrl())
                .homework(content.getHomework() == null ? null : withoutAnswerUrl(content.getHomework()))
                .vocabularies(content.getVocabularies()).build();
    }

    public List<VocabularyResponseDto> vocabularies(UUID id) {
        requireVideo(id);
        return videos.getVocabularies(id);
    }

    @Transactional
    public StartExamResponse startExam(UUID id, UUID token) {
        return startExam(id, token, null);
    }

    /** {@code ticket}: vé giữ chỗ của chiến dịch, mở được đề của tuần dù đề không dành cho khách. */
    @Transactional
    public StartExamResponse startExam(UUID id, UUID token, UUID ticket) {
        boolean invited = seats.opens(ticket, id);
        StartExamResponse started = start(invited ? requireExam(id) : requireSampleExam(id, token), token);
        if (invited) {
            seats.started(ticket, started.getSubmissionId());
        }
        return started;
    }

    @Transactional
    public StartExamResponse startHomework(UUID id, UUID token) {
        return start(requireHomework(id), token);
    }

    private StartExamResponse start(ExamSnapshot exam, UUID token) {
        LocalDateTime now = now();
        if (token != null) {
            GuestAttempt attempt = requireAttempt(token, exam.examId(), false);
            ensureActive(attempt, exam, now, false);
            return startResponse(attempt, exam);
        }
        if (exam.examType() == ExamType.MOCK
                && (exam.durationMinutes() == null || exam.durationMinutes() < 1)) {
            throw error(HttpStatus.CONFLICT, "Đề thi chưa có thời lượng hợp lệ.");
        }
        // Chặn spam làm đầy DB; ngưỡng tính theo 24 giờ gần nhất.
        if (attempts.countByStartedAtAfter(now.minus(SESSION_TTL)) >= maxAttemptsPerDay) {
            throw error(HttpStatus.SERVICE_UNAVAILABLE, "Đã đạt giới hạn phiên khách, vui lòng thử lại sau.");
        }
        return startResponse(attempts.save(newAttempt(exam, now)), exam);
    }

    private static GuestAttempt newAttempt(ExamSnapshot exam, LocalDateTime startedAt) {
        List<UUID> order = exam.shuffleParts() && exam.examType() != ExamType.HOMEWORK
                ? PartOrder.shuffled(exam)
                : exam.parts().stream().map(ExamSnapshot.PartSnap::id).toList();
        Map<UUID, Integer> recommendedTimes = new HashMap<>();
        exam.parts().forEach(part -> recommendedTimes.put(part.id(), part.recommendedTimeSeconds()));
        return GuestAttempt.builder().examId(exam.examId()).mode(exam.examType().name())
                .startedAt(startedAt).totalQuestions(exam.totalQuestions())
                .partOrder(new ArrayList<>(order)).partSeconds(new HashMap<>())
                .recommendedTimes(recommendedTimes).build();
    }

    public ExamResponseDto examDetail(UUID id, UUID token) {
        ExamSnapshot exam = requireSampleExam(id, token);
        GuestAttempt attempt = requireAttempt(token, id, false);
        ExamResponseDto dto = withoutAnswerUrl(exams.getExamDetail(id, false));
        Map<UUID, ExamResponseDto.ExamPartDto> parts = dto.getParts().stream()
                .collect(Collectors.toMap(ExamResponseDto.ExamPartDto::getId, p -> p));
        Map<UUID, Integer> indexes = PartOrder.indexes(attempt.getPartOrder());
        int[] number = { 0 };
        List<ExamResponseDto.ExamPartDto> ordered = attempt.getPartOrder().stream().map(parts::get)
                .map(part -> part.toBuilder().displayIndex(indexes.get(part.getId()))
                        .questions(part.getQuestions().stream()
                                .map(q -> q.toBuilder().displayNumber(++number[0]).build()).toList())
                        .build())
                .toList();
        return dto.toBuilder().parts(ordered).build();
    }

    @Transactional
    public void track(UUID id, UUID partId, UUID token) {
        ExamSnapshot exam = requireSampleExam(id, token);
        GuestAttempt attempt = requireAttempt(token, id, true);
        LocalDateTime now = now();
        ensureActive(attempt, exam, now, false);
        if (!exam.partIds().contains(partId)) {
            throw error(HttpStatus.BAD_REQUEST, "Part không thuộc đề thi.");
        }
        if (partId.equals(attempt.getActivePartId())) {
            return;
        }
        attempt.setPartSeconds(elapsedSeconds(attempt, now));
        attempt.setActivePartId(partId);
        attempt.setActivePartStartedAt(now);
        attempts.save(attempt);
    }

    @Transactional
    public ExamResultResponse submitExam(UUID id, UUID token, SubmitExamRequest request) {
        return submit(requireSampleExam(id, token), token, request);
    }

    public List<ExamResultResponse.PartTimeLogDto> partLogs(UUID id, UUID token) {
        ExamSnapshot exam = requireSampleExam(id, token);
        GuestAttempt attempt = requireAttempt(token, id, false);
        return logs(attempt, exam, attempt.getSubmittedAt() == null ? now() : attempt.getSubmittedAt());
    }

    public AnswerUrlResponse answerUrl(UUID id, UUID token) {
        requireSampleExam(id, token);
        requireSubmitted(requireAttempt(token, id, false));
        String url = exams.getExamDetail(id, false).getAnswersUrl();
        if (url == null || url.isBlank()) {
            throw error(HttpStatus.NOT_FOUND, "Đề thi chưa có answer_url.");
        }
        return AnswerUrlResponse.builder().answerUrl(url).build();
    }

    @Transactional
    public ExamResultResponse submitHomework(UUID id, UUID token, SubmitExamRequest request) {
        return submit(requireHomework(id), token, request);
    }

    public HomeworkAnswersResponse homeworkAnswers(UUID id, UUID token) {
        ExamSnapshot homework = requireHomework(id);
        requireSubmitted(requireAttempt(token, homework.examId(), false));
        return videos.getHomeworkAnswers(id);
    }

    private ExamResultResponse submit(ExamSnapshot exam, UUID token, SubmitExamRequest request) {
        if (request == null)
            throw error(HttpStatus.BAD_REQUEST, "Thiếu nội dung bài nộp.");
        GuestAttempt attempt = requireAttempt(token, exam.examId(), true);
        // Nộp lặp (mất mạng, bấm lại) luôn trả kết quả của lần nộp đầu.
        if (attempt.getSubmittedAt() != null)
            return grade(attempt, exam, savedAnswers(attempt), attempt.getSubmittedAt());
        LocalDateTime now = now();
        ensureActive(attempt, exam, now, true);
        Map<UUID, Integer> partSeconds = elapsedSeconds(attempt, now);
        ReportedPartTimes.read(request, exam.partIds(), attempt.getStartedAt(), now).forEach((partId, seconds) ->
                partSeconds.compute(partId, (id, measured) -> ReportedPartTimes.lower(measured, seconds)));
        attempt.setPartSeconds(partSeconds);
        attempt.setActivePartId(null);
        attempt.setActivePartStartedAt(null);
        ExamResultResponse result;
        try {
            result = grade(attempt, exam, request, now);
        } catch (IllegalArgumentException ex) {
            throw error(HttpStatus.BAD_REQUEST, ex.getMessage());
        }
        Map<UUID, String> answers = new HashMap<>();
        result.getDetails().forEach(detail -> answers.put(detail.getQuestionId(), detail.getSelectedOpt()));
        attempt.setAnswers(answers);
        attempt.setTotalCorrect(result.getTotalCorrect());
        attempt.setSubmittedAt(now);
        attempts.save(attempt);
        return result;
    }

    private ExamResultResponse grade(GuestAttempt attempt, ExamSnapshot exam, SubmitExamRequest request,
            LocalDateTime submittedAt) {
        return submissions.gradeGuest(exam, attempt.getPartOrder(), attempt.getStartedAt(), submittedAt,
                request, logs(attempt, exam, submittedAt), videos.getGuestAccessibleVideoIds());
    }

    private static SubmitExamRequest savedAnswers(GuestAttempt attempt) {
        SubmitExamRequest request = new SubmitExamRequest();
        request.setAnswers(attempt.getAnswers().entrySet().stream().map(entry -> {
            SubmitExamRequest.UserAnswerDto answer = new SubmitExamRequest.UserAnswerDto();
            answer.setQuestionId(entry.getKey());
            answer.setSelectedOpt(entry.getValue());
            return answer;
        }).toList());
        return request;
    }

    private static List<ExamResultResponse.PartTimeLogDto> logs(
            GuestAttempt attempt, ExamSnapshot exam, LocalDateTime until) {
        Map<UUID, Integer> totals = elapsedSeconds(attempt, until);
        Map<UUID, String> names = exam.parts().stream()
                .collect(Collectors.toMap(ExamSnapshot.PartSnap::id, ExamSnapshot.PartSnap::name));
        Map<UUID, Integer> indexes = PartOrder.indexes(attempt.getPartOrder());
        return attempt.getPartOrder().stream()
                .map(id -> ExamResultResponse.PartTimeLogDto.builder().partId(id)
                        .partName(names.get(id))
                        .displayIndex(indexes.get(id))
                        .timeSpentSeconds(totals.get(id))
                        .recommendedTimeSeconds(attempt.getRecommendedTimes().get(id))
                        .build())
                .toList();
    }

    /** Tổng giây mỗi part tới thời điểm {@code until}, gồm cả part đang mở. */
    private static Map<UUID, Integer> elapsedSeconds(GuestAttempt attempt, LocalDateTime until) {
        Map<UUID, Integer> totals = new HashMap<>(attempt.getPartSeconds());
        if (attempt.getActivePartId() != null) {
            int elapsed = Math.toIntExact(Math.max(0,
                    Duration.between(attempt.getActivePartStartedAt(), until).getSeconds()));
            totals.merge(attempt.getActivePartId(), elapsed, Math::addExact);
        }
        return totals;
    }

    private void ensureActive(GuestAttempt attempt, ExamSnapshot exam, LocalDateTime now, boolean submit) {
        if (attempt.getSubmittedAt() != null)
            throw error(HttpStatus.CONFLICT, "Lượt làm đã được nộp.");
        if (exam.examType() == ExamType.MOCK && !now.isBefore(
                attempt.getStartedAt().plusMinutes(exam.durationMinutes()).plusSeconds(submit ? graceSeconds : 0))) {
            throw error(HttpStatus.CONFLICT, "Lượt thi đã hết thời gian.");
        }
    }

    private StartExamResponse startResponse(GuestAttempt attempt, ExamSnapshot exam) {
        Map<UUID, ExamSnapshot.PartSnap> parts = exam.parts().stream()
                .collect(Collectors.toMap(ExamSnapshot.PartSnap::id, p -> p));
        Map<UUID, Integer> indexes = PartOrder.indexes(attempt.getPartOrder());
        Integer limit = exam.examType() == ExamType.MOCK ? exam.durationMinutes() : null;
        return StartExamResponse.builder().submissionId(attempt.getId()).examId(exam.examId())
                .mode(exam.examType().name()).totalQuestions(exam.totalQuestions())
                .timeLimitMinutes(limit).serverNow(OffsetDateTime.now(clock))
                .startedAt(attempt.getStartedAt().atZone(clock.getZone()).toOffsetDateTime())
                .expiresAt(limit == null ? null
                        : attempt.getStartedAt().plusMinutes(limit)
                                .atZone(clock.getZone()).toOffsetDateTime())
                .partOrder(attempt.getPartOrder()).parts(attempt.getPartOrder().stream().map(parts::get)
                        .map(p -> StartExamResponse.PartTimeDto.builder().partId(p.id())
                                .partName(p.name()).orderIndex(p.orderIndex())
                                .displayIndex(indexes.get(p.id()))
                                .recommendedTimeSeconds(attempt.getRecommendedTimes().get(p.id())).build())
                        .toList())
                .build();
    }

    /** Lượt đã mở bằng vé thì chính mã lượt là chìa khóa cho các bước sau. */
    private ExamSnapshot requireSampleExam(UUID id, UUID token) {
        ExamSnapshot exam = requireExam(id);
        if (!exam.guestAccessible() && (token == null || attempts.findById(token)
                .filter(attempt -> id.equals(attempt.getExamId())).isEmpty())) {
            throw error(HttpStatus.FORBIDDEN, "Đề này dành cho học viên ICE English.");
        }
        return exam;
    }

    private ExamSnapshot requireExam(UUID id) {
        ExamSnapshot exam = requirePublished(id);
        if (exam.examType() != ExamType.GENERAL_EXAM && exam.examType() != ExamType.MOCK) {
            throw error(HttpStatus.NOT_FOUND, "Không tìm thấy đề mẫu.");
        }
        return exam;
    }

    private ExamSnapshot requireHomework(UUID id) {
        requireVideo(id);
        UUID homeworkId = videos.getHomework(id).getId();
        ExamSnapshot homework = requirePublished(homeworkId);
        if (homework.examType() != ExamType.HOMEWORK) {
            throw error(HttpStatus.NOT_FOUND, "Không tìm thấy homework mẫu.");
        }
        return homework;
    }

    private ExamSnapshot requirePublished(UUID id) {
        return snapshots.find(id).filter(e -> e.status() == ExamStatus.PUBLISHED)
                .orElseThrow(() -> error(HttpStatus.NOT_FOUND, "Không tìm thấy nội dung mẫu."));
    }

    private void requireVideo(UUID id) {
        videos.requireGuestAccess(id);
    }

    private GuestAttempt requireAttempt(UUID token, UUID examId, boolean lock) {
        if (token != null) {
            GuestAttempt attempt = (lock ? attempts.findLockedById(token) : attempts.findById(token)).orElse(null);
            if (attempt != null && examId.equals(attempt.getExamId())
                    && now().isBefore(attempt.getStartedAt().plus(SESSION_TTL))) {
                return attempt;
            }
        }
        throw error(HttpStatus.NOT_FOUND, "Phiên khách không tồn tại hoặc đã hết hạn.");
    }

    private static void requireSubmitted(GuestAttempt attempt) {
        if (attempt.getSubmittedAt() == null) {
            throw error(HttpStatus.FORBIDDEN, "Chỉ xem được đáp án sau khi nộp bài.");
        }
    }

    /** PostgreSQL chỉ giữ tới micro giây; cắt sẵn để giá trị trả về khớp với giá trị đọc lại từ DB. */
    private LocalDateTime now() {
        return LocalDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
    }

    private static ExamResponseDto withoutAnswerUrl(ExamResponseDto dto) {
        return dto.toBuilder().answersUrl(null).build();
    }

    private static ResponseStatusException error(HttpStatus status, String message) {
        return new ResponseStatusException(status, message);
    }
}
