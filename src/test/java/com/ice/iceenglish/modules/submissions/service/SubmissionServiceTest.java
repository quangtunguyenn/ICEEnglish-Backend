package com.ice.iceenglish.modules.submissions.service;

import com.ice.iceenglish.modules.exams.dto.ExamSnapshot;
import com.ice.iceenglish.modules.exams.entity.Exam;
import com.ice.iceenglish.modules.exams.entity.ExamPart;
import com.ice.iceenglish.modules.exams.entity.Question;
import com.ice.iceenglish.modules.exams.enums.ExamStatus;
import com.ice.iceenglish.modules.exams.enums.ExamType;
import com.ice.iceenglish.modules.exams.enums.PartType;
import com.ice.iceenglish.core.time.ServerTime;
import com.ice.iceenglish.modules.exams.repository.ExamPartRepository;
import com.ice.iceenglish.modules.exams.repository.ExamRepository;
import com.ice.iceenglish.modules.exams.repository.QuestionRepository;
import com.ice.iceenglish.modules.exams.service.ExamSnapshotService;
import com.ice.iceenglish.modules.submissions.dto.ExamResultResponse;
import com.ice.iceenglish.modules.submissions.dto.HomeworkReviewResponse;
import com.ice.iceenglish.modules.submissions.dto.PracticeHistoryResponse;
import com.ice.iceenglish.modules.submissions.dto.SubmissionAnswer;
import com.ice.iceenglish.modules.submissions.dto.SubmitExamRequest;
import com.ice.iceenglish.modules.submissions.entity.Submission;
import com.ice.iceenglish.modules.submissions.entity.PartTimeLog;
import com.ice.iceenglish.modules.submissions.repository.PartTimeLogRepository;
import com.ice.iceenglish.modules.submissions.repository.SubDetailRepository;
import com.ice.iceenglish.modules.submissions.repository.SubmissionRepository;
import com.ice.iceenglish.modules.users.entity.User;
import com.ice.iceenglish.modules.users.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Optional;
import java.util.UUID;
import java.util.Map;
import java.util.Set;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SubmissionServiceTest {

    @Mock private SubmissionRepository submissionRepository;
    @Mock private SubDetailRepository subDetailRepository;
    @Mock private PartTimeLogRepository partTimeLogRepository;
    @Mock private QuestionRepository questionRepository;
    @Mock private ExamPartRepository examPartRepository;
    @Mock private ExamRepository examRepository;
    @Mock private ExamSnapshotService examSnapshotService;
    @Mock private UserRepository userRepository;
    @Mock private Clock serverClock;
    @InjectMocks private SubmissionService service;

    private final UUID examId = UUID.randomUUID();
    private final UUID submissionId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final UUID videoId = UUID.randomUUID();
    private final UUID correctId = UUID.randomUUID();
    private final UUID incorrectId = UUID.randomUUID();
    private final UUID unansweredId = UUID.randomUUID();
    private final UUID noVideoId = UUID.randomUUID();
    private final UUID clozePartId = UUID.randomUUID();
    private final UUID grammarPartId = UUID.randomUUID();
    private Exam exam;
    private Submission submission;
    private ExamSnapshot snapshot;

    @BeforeEach
    void setUp() {
        lenient().when(serverClock.instant()).thenReturn(Instant.parse("2026-11-07T10:00:00Z"));
        lenient().when(serverClock.getZone()).thenReturn(ServerTime.ZONE_ID);
        exam = Exam.builder().id(examId).title("Practice").build();
        User user = User.builder().id(userId).username("student").role("STUDENT").build();
        submission = Submission.builder()
                .id(submissionId).exam(exam).user(user).totalQuestions(4).totalCorrect(2).build();
        ExamSnapshot.VideoSnap video = new ExamSnapshot.VideoSnap(videoId, "Video", "https://example.com/video");
        ExamSnapshot.VideoSnap secondVideo = new ExamSnapshot.VideoSnap(
                UUID.randomUUID(), "Second video", "https://example.com/video-2");
        snapshot = new ExamSnapshot(examId, "Practice", ExamType.GENERAL_EXAM,
                ExamStatus.PUBLISHED, null, List.of(
                new ExamSnapshot.PartSnap(clozePartId, "Cloze", PartType.CLOZE_TEST,
                        "Cloze passage", null, 1, false, null, 240),
                new ExamSnapshot.PartSnap(grammarPartId, "Grammar", PartType.GRAMMAR, null, null, 2)), List.of(
                question(correctId, 1, clozePartId, PartType.CLOZE_TEST, video),
                questionWithVideos(incorrectId, 2, clozePartId, PartType.CLOZE_TEST, List.of(video, secondVideo)),
                question(unansweredId, 3, grammarPartId, PartType.GRAMMAR, video),
                question(noVideoId, 4, grammarPartId, PartType.GRAMMAR, null)));

        lenient().when(userRepository.findByUsername("student")).thenReturn(Optional.of(user));
        lenient().when(subDetailRepository.findAnswersBySubmissionId(submissionId)).thenReturn(List.of(
                new SubmissionAnswer(correctId, "A", true),
                new SubmissionAnswer(incorrectId, "B", false),
                new SubmissionAnswer(unansweredId, null, false),
                new SubmissionAnswer(noVideoId, "A", true)));
        lenient().when(examSnapshotService.find(examId)).thenReturn(Optional.of(snapshot));
        lenient().when(partTimeLogRepository.findBySubmissionIdWithPart(submissionId)).thenReturn(List.of());
    }

    @Test
    void progressCombinesRecentScoresUnfinishedWorkAndAccuracyByPart() {
        List<String> modes = List.of("GENERAL_EXAM", "MOCK");
        submission.setMode("GENERAL_EXAM");
        submission.setSubmittedAt(LocalDateTime.of(2026, 11, 6, 20, 0));
        when(submissionRepository.findRecentSubmitted(userId, modes, PageRequest.of(0, 20)))
                .thenReturn(List.of(submission));
        SubmissionRepository.ModeExamCount practiced = mock(SubmissionRepository.ModeExamCount.class);
        when(practiced.getMode()).thenReturn("GENERAL_EXAM");
        when(practiced.getExams()).thenReturn(7L);
        when(submissionRepository.countSubmittedExamsByMode(userId, modes)).thenReturn(List.of(practiced));
        // 07/11/2026 là thứ Bảy nên tuần bắt đầu từ thứ Hai 02/11.
        when(submissionRepository.countByUserIdAndModeInAndSubmittedAtGreaterThanEqual(
                userId, modes, LocalDateTime.of(2026, 11, 2, 0, 0))).thenReturn(2L);
        SubDetailRepository.PartAccuracyData accuracy = mock(SubDetailRepository.PartAccuracyData.class);
        when(accuracy.getPartType()).thenReturn(PartType.ARRANGEMENT);
        when(accuracy.getAnswered()).thenReturn(5L);
        when(accuracy.getCorrect()).thenReturn(2L);
        when(subDetailRepository.findPartAccuracyBySubmissionIds(List.of(submissionId))).thenReturn(List.of(accuracy));
        Submission draft = Submission.builder().exam(exam).mode("GENERAL_EXAM")
                .startedAt(LocalDateTime.of(2026, 11, 1, 8, 0)).build();
        Submission expiredMock = Submission.builder().exam(exam).mode("MOCK").timeLimitMinutes(50)
                .startedAt(LocalDateTime.of(2026, 11, 7, 15, 0)).build();
        when(submissionRepository.findUnsubmitted(userId, modes, ExamStatus.PUBLISHED, PageRequest.of(0, 10)))
                .thenReturn(List.of(draft, expiredMock));

        var progress = service.getProgress("student");

        assertEquals(7, progress.practicedExamCount());
        assertEquals(0, progress.mockExamCount());
        assertEquals(2, progress.submissionsThisWeek());
        assertEquals(5.0, progress.recent().get(0).score());
        assertEquals("Practice", progress.recent().get(0).examTitle());
        assertEquals(1, progress.inProgress().size());
        assertEquals("GENERAL_EXAM", progress.inProgress().get(0).mode());
        assertEquals("ARRANGEMENT", progress.partAccuracy().get(0).partType());
        assertEquals(2, progress.partAccuracy().get(0).correct());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void practiceReviewIncludesEveryLinkedVideoRegardlessOfAnswerVisibility(boolean revealed) throws Exception {
        exam.setAnswersRevealed(revealed);
        when(submissionRepository.findFirstByUserIdAndExamIdAndModeAndSubmittedAtIsNotNullOrderBySubmittedAtDesc(
                userId, examId, "GENERAL_EXAM")).thenReturn(Optional.of(submission));

        ExamResultResponse result = service.reviewLatestPractice(examId, "student");

        assertEquals(4, result.getDetails().size());
        for (int i = 0; i < 3; i++) {
            ExamResultResponse.QuestionResultDto detail = result.getDetails().get(i);
            assertNotNull(detail.getRelatedVideo());
            assertEquals(videoId, detail.getRelatedVideo().getVideoId());
            assertEquals("Video", detail.getRelatedVideo().getVideoTitle());
            assertEquals("https://example.com/video", detail.getRelatedVideo().getVideoUrl());
            assertEquals(i == 1 ? 2 : 1, detail.getRelatedVideos().size());
            assertEquals(revealed ? "A" : null, detail.getCorrectOpt());
            assertEquals(revealed ? "Explanation" : null, detail.getExplanation());
        }
        assertNull(result.getDetails().get(3).getRelatedVideo());
        assertEquals(revealed ? "A" : null, result.getDetails().get(3).getCorrectOpt());
        assertEquals(revealed ? "Explanation" : null, result.getDetails().get(3).getExplanation());
        assertTrue(result.getDetails().get(0).getIsCorrect());
        assertFalse(result.getDetails().get(1).getIsCorrect());
        assertNull(result.getDetails().get(2).getSelectedOpt());

        assertReviewContent(result);
    }

    @Test
    void scoreIsOutOfTenWhateverTheNumberOfQuestions() {
        assertEquals(10, ExamResultAssembler.score(6, 6));
        assertEquals(8.25, ExamResultAssembler.score(33, 40));
        assertEquals(3.33, ExamResultAssembler.score(1, 3));
        assertEquals(10, ExamResultAssembler.score(50, 50));
        assertEquals(0, ExamResultAssembler.score(0, 0));
        assertEquals(0, ExamResultAssembler.score(null, null));
    }

    @Test
    void studentsSeeTheAnswersOfAnExamThatIsOpenToGuests() {
        exam.setAnswersRevealed(false);
        exam.setGuestAccessible(true);
        submission.setSubmittedAt(LocalDateTime.of(2026, 11, 6, 14, 30));
        when(submissionRepository.findById(submissionId)).thenReturn(Optional.of(submission));

        ExamResultResponse result = service.reviewSubmission(submissionId, "student");

        assertEquals("A", result.getDetails().get(0).getCorrectOpt());
    }

    @Test
    void aResultLinkOnlyOpensForItsOwner() {
        submission.setSubmittedAt(LocalDateTime.of(2026, 11, 6, 14, 30));
        submission.setUser(User.builder().id(UUID.randomUUID()).build());
        when(submissionRepository.findById(submissionId)).thenReturn(Optional.of(submission));

        assertEquals(404, assertThrows(ResponseStatusException.class,
                () -> service.reviewSubmission(submissionId, "student")).getStatusCode().value());
    }

    @Test
    void practiceHistoryReturnsOnlyPagedSubmissionSummariesWithVietnamTimestamp() {
        exam.setExamType(ExamType.GENERAL_EXAM);
        submission.setSubmittedAt(LocalDateTime.of(2026, 11, 6, 14, 30));
        PageImpl<Submission> page = new PageImpl<>(
                List.of(submission), PageRequest.of(0, 20), 1);
        when(examRepository.findById(examId)).thenReturn(Optional.of(exam));
        when(submissionRepository.findByUserUsernameAndExamIdAndModeAndSubmittedAtIsNotNull(
                eq("student"), eq(examId), eq("GENERAL_EXAM"), any(Pageable.class)))
                .thenReturn(page);

        PracticeHistoryResponse result = service.getPracticeHistory(examId, "student", 0, 20);

        assertEquals(examId, result.getExamId());
        assertEquals("Practice", result.getExamTitle());
        assertEquals(1, result.getTotalElements());
        assertEquals(1, result.getTotalPages());
        assertEquals(1, result.getItems().size());
        assertEquals(submissionId, result.getItems().get(0).getSubmissionId());
        assertEquals(7 * 60 * 60, result.getItems().get(0).getSubmittedAt().getOffset().getTotalSeconds());
        assertEquals(5.0, result.getItems().get(0).getScore());
    }

    @Test
    void reviewPracticeSubmissionUsesRequestedOwnedSubmissionAndRevealPolicy() {
        exam.setAnswersRevealed(false);
        LocalDateTime submittedAt = LocalDateTime.of(2026, 11, 6, 14, 30);
        submission.setSubmittedAt(submittedAt);
        when(submissionRepository.findByIdAndUserUsernameAndModeAndSubmittedAtIsNotNull(
                submissionId, "student", "GENERAL_EXAM")).thenReturn(Optional.of(submission));

        ExamResultResponse result = service.reviewPracticeSubmission(submissionId, "student");

        assertEquals(submissionId, result.getSubmissionId());
        assertEquals(7 * 60 * 60, result.getSubmittedAt().getOffset().getTotalSeconds());
        assertEquals(submittedAt.atZone(ServerTime.ZONE_ID).toInstant(),
                result.getSubmittedAt().toInstant());
        assertEquals(4, result.getDetails().size());
        assertNull(result.getDetails().get(0).getCorrectOpt());
        assertNull(result.getDetails().get(0).getExplanation());
        assertNull(result.getDetails().get(2).getSelectedOpt());
    }

    @Test
    void latestScoresAreLoadedInBulkForTheRequestedMode() {
        SubmissionRepository.LatestExamScore latest = mock(SubmissionRepository.LatestExamScore.class);
        when(latest.getExamId()).thenReturn(examId);
        when(latest.getTotalCorrect()).thenReturn(30);
        when(latest.getTotalQuestions()).thenReturn(40);
        when(submissionRepository.findLatestScoresByExamIds(
                "student", "MOCK", List.of(examId))).thenReturn(List.of(latest));

        var scores = service.getLatestScoresByExamIds("student", "MOCK", List.of(examId));

        assertEquals(Map.of(examId, 7.5), scores);
    }

    @Test
    void attemptedExamIdsIncludeAnyStartedSubmission() {
        when(submissionRepository.findAttemptedExamIds(
                "student", "GENERAL_EXAM", List.of(examId))).thenReturn(List.of(examId));

        assertEquals(Set.of(examId), service.getAttemptedExamIds(
                "student", "GENERAL_EXAM", List.of(examId)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"MOCK", "GENERAL_EXAM"})
    void partSwitchAccumulatesElapsedTimeFromServerClock(String mode) {
        submission.setMode(mode);
        submission.setTimeLimitMinutes("MOCK".equals(mode) ? 120 : null);
        submission.setStartedAt(LocalDateTime.of(2026, 11, 7, 16, 0));
        org.mockito.Mockito.doReturn(
                Instant.parse("2026-11-07T10:00:00Z"),
                Instant.parse("2026-11-07T10:03:00Z"))
                .when(serverClock).instant();
        when(submissionRepository.findByIdAndUserUsernameForUpdate(submissionId, "student"))
                .thenReturn(Optional.of(submission));
        when(examPartRepository.getReferenceById(clozePartId))
                .thenReturn(ExamPart.builder().id(clozePartId).build());
        when(examPartRepository.getReferenceById(grammarPartId))
                .thenReturn(ExamPart.builder().id(grammarPartId).build());

        service.trackPartTime(submissionId, clozePartId, "student");
        service.trackPartTime(submissionId, grammarPartId, "student");

        ArgumentCaptor<PartTimeLog> logCaptor = ArgumentCaptor.forClass(PartTimeLog.class);
        verify(partTimeLogRepository).save(logCaptor.capture());
        assertEquals(clozePartId, logCaptor.getValue().getPart().getId());
        assertEquals(180, logCaptor.getValue().getTimeSpentSeconds());
        assertEquals(grammarPartId, submission.getActivePart().getId());
        assertEquals(LocalDateTime.of(2026, 11, 7, 17, 3), submission.getActivePartStartedAt());
    }

    @Test
    void reopeningAPartAddsItsLaterIntervalToTheExistingTotal() {
        submission.setMode("GENERAL_EXAM");
        submission.setStartedAt(LocalDateTime.of(2026, 11, 7, 16, 0));
        org.mockito.Mockito.doReturn(
                Instant.parse("2026-11-07T10:00:00Z"),
                Instant.parse("2026-11-07T10:00:10Z"),
                Instant.parse("2026-11-07T10:00:15Z"),
                Instant.parse("2026-11-07T10:00:22Z"))
                .when(serverClock).instant();
        when(submissionRepository.findByIdAndUserUsernameForUpdate(submissionId, "student"))
                .thenReturn(Optional.of(submission));
        when(examPartRepository.getReferenceById(clozePartId))
                .thenReturn(ExamPart.builder().id(clozePartId).build());
        when(examPartRepository.getReferenceById(grammarPartId))
                .thenReturn(ExamPart.builder().id(grammarPartId).build());
        Map<UUID, PartTimeLog> savedLogs = new HashMap<>();
        when(partTimeLogRepository.findBySubmissionIdAndPartId(eq(submissionId), any()))
                .thenAnswer(invocation -> Optional.ofNullable(savedLogs.get(invocation.getArgument(1))));
        when(partTimeLogRepository.save(any())).thenAnswer(invocation -> {
            PartTimeLog log = invocation.getArgument(0);
            savedLogs.put(log.getPart().getId(), log);
            return log;
        });

        service.trackPartTime(submissionId, clozePartId, "student");
        service.trackPartTime(submissionId, grammarPartId, "student");
        service.trackPartTime(submissionId, clozePartId, "student");
        service.trackPartTime(submissionId, grammarPartId, "student");

        assertEquals(17, savedLogs.get(clozePartId).getTimeSpentSeconds());
        assertEquals(5, savedLogs.get(grammarPartId).getTimeSpentSeconds());
    }

    @Test
    void aRecordedIntervalBelowOneSecondIsZeroNotNull() {
        submission.setMode("GENERAL_EXAM");
        submission.setStartedAt(LocalDateTime.of(2026, 11, 7, 16, 0));
        org.mockito.Mockito.doReturn(
                Instant.parse("2026-11-07T10:00:00Z"),
                Instant.parse("2026-11-07T10:00:00Z"))
                .when(serverClock).instant();
        when(submissionRepository.findByIdAndUserUsernameForUpdate(submissionId, "student"))
                .thenReturn(Optional.of(submission));
        when(examPartRepository.getReferenceById(clozePartId))
                .thenReturn(ExamPart.builder().id(clozePartId).build());
        when(examPartRepository.getReferenceById(grammarPartId))
                .thenReturn(ExamPart.builder().id(grammarPartId).build());

        service.trackPartTime(submissionId, clozePartId, "student");
        service.trackPartTime(submissionId, grammarPartId, "student");

        ArgumentCaptor<PartTimeLog> logCaptor = ArgumentCaptor.forClass(PartTimeLog.class);
        verify(partTimeLogRepository).save(logCaptor.capture());
        assertEquals(0, logCaptor.getValue().getTimeSpentSeconds());
    }

    @Test
    void startSnapshotsRecommendationsAndCreatesNullLogsForUnvisitedParts() {
        User user = submission.getUser();
        when(userRepository.findByUsernameForUpdate("student")).thenReturn(Optional.of(user));
        when(submissionRepository.findFirstByUserUsernameAndExamIdAndSubmittedAtIsNullOrderByStartedAtDesc(
                "student", examId)).thenReturn(Optional.empty());
        when(examRepository.getReferenceById(examId)).thenReturn(exam);
        when(submissionRepository.save(any())).thenAnswer(invocation -> {
            Submission saved = invocation.getArgument(0);
            saved.setId(submissionId);
            return saved;
        });
        when(examPartRepository.getReferenceById(clozePartId))
                .thenReturn(ExamPart.builder().id(clozePartId).build());
        when(examPartRepository.getReferenceById(grammarPartId))
                .thenReturn(ExamPart.builder().id(grammarPartId).build());
        List<PartTimeLog> savedLogs = new ArrayList<>();
        when(partTimeLogRepository.saveAll(anyList())).thenAnswer(invocation -> {
            savedLogs.addAll(invocation.getArgument(0));
            return savedLogs;
        });
        when(partTimeLogRepository.findBySubmissionIdWithPart(submissionId)).thenAnswer(
                invocation -> savedLogs);

        var response = service.startExam(examId, "student");

        assertEquals(240, response.getParts().get(0).getRecommendedTimeSeconds());
        assertNull(response.getParts().get(1).getRecommendedTimeSeconds());
        assertEquals(2, savedLogs.size());
        assertEquals(240, savedLogs.get(0).getRecommendedTimeSeconds());
        assertNull(savedLogs.get(0).getTimeSpentSeconds());
        assertNull(savedLogs.get(1).getRecommendedTimeSeconds());
        assertNull(savedLogs.get(1).getTimeSpentSeconds());
    }

    @Test
    void partLogsIncludeUnvisitedPartsInTheSavedOrderAndLeaveUnknownValuesNull() {
        submission.setPartOrder(List.of(grammarPartId, clozePartId));
        when(submissionRepository.findByIdAndUserUsername(submissionId, "student"))
                .thenReturn(Optional.of(submission));
        when(partTimeLogRepository.findBySubmissionIdWithPart(submissionId)).thenReturn(List.of(
                PartTimeLog.builder().part(ExamPart.builder().id(clozePartId).partName("Cloze").build())
                        .timeSpentSeconds(280).recommendedTimeSeconds(240).build(),
                PartTimeLog.builder().part(ExamPart.builder().id(grammarPartId).partName("Grammar").build())
                        .timeSpentSeconds(null).recommendedTimeSeconds(null).build()));

        List<ExamResultResponse.PartTimeLogDto> logs =
                service.getPartTimeLogs(submissionId, "student");

        assertEquals(2, logs.size());
        assertEquals(grammarPartId, logs.get(0).getPartId());
        assertEquals("Grammar", logs.get(0).getPartName());
        assertEquals(1, logs.get(0).getDisplayIndex());
        assertNull(logs.get(0).getTimeSpentSeconds());
        assertNull(logs.get(0).getRecommendedTimeSeconds());
        assertEquals(clozePartId, logs.get(1).getPartId());
        assertEquals(2, logs.get(1).getDisplayIndex());
        assertEquals(280, logs.get(1).getTimeSpentSeconds());
        assertEquals(240, logs.get(1).getRecommendedTimeSeconds());
    }

    @Test
    void partLogsUseRecommendationCapturedForTheAttempt() {
        submission.setPartOrder(List.of(clozePartId, grammarPartId));
        ExamSnapshot changedExam = new ExamSnapshot(examId, "Practice", ExamType.GENERAL_EXAM,
                ExamStatus.PUBLISHED, null, List.of(
                new ExamSnapshot.PartSnap(clozePartId, "Cloze", PartType.CLOZE_TEST,
                        "Cloze passage", null, 1, false, null, 360),
                new ExamSnapshot.PartSnap(grammarPartId, "Grammar", PartType.GRAMMAR,
                        null, null, 2)), snapshot.questions());
        when(examSnapshotService.find(examId)).thenReturn(Optional.of(changedExam));
        when(submissionRepository.findByIdAndUserUsername(submissionId, "student"))
                .thenReturn(Optional.of(submission));
        when(partTimeLogRepository.findBySubmissionIdWithPart(submissionId)).thenReturn(List.of(
                PartTimeLog.builder().part(ExamPart.builder().id(clozePartId).partName("Cloze").build())
                        .timeSpentSeconds(280).recommendedTimeSeconds(240).build()));

        List<ExamResultResponse.PartTimeLogDto> logs =
                service.getPartTimeLogs(submissionId, "student");

        assertEquals(360, changedExam.parts().get(0).recommendedTimeSeconds());
        assertEquals(240, logs.get(0).getRecommendedTimeSeconds());
    }

    @Test
    void partLogsIncludeElapsedTimeForTheCurrentlyActivePart() {
        submission.setActivePart(ExamPart.builder().id(clozePartId).build());
        submission.setActivePartStartedAt(LocalDateTime.of(2026, 11, 7, 16, 58));
        when(submissionRepository.findByIdAndUserUsername(submissionId, "student"))
                .thenReturn(Optional.of(submission));
        when(partTimeLogRepository.findBySubmissionIdWithPart(submissionId)).thenReturn(List.of(
                PartTimeLog.builder().part(ExamPart.builder().id(clozePartId).partName("Cloze").build())
                        .timeSpentSeconds(100).recommendedTimeSeconds(240).build()));

        List<ExamResultResponse.PartTimeLogDto> logs =
                service.getPartTimeLogs(submissionId, "student");

        assertEquals(220, logs.get(0).getTimeSpentSeconds());
        assertEquals(240, logs.get(0).getRecommendedTimeSeconds());
    }

    @Test
    void submitFinalizesActivePartUsingServerTimeInsteadOfClientPartLogs() {
        submission.setMode("MOCK");
        submission.setStartedAt(LocalDateTime.of(2026, 11, 7, 16, 0));
        submission.setActivePart(ExamPart.builder().id(clozePartId).build());
        submission.setActivePartStartedAt(LocalDateTime.of(2026, 11, 7, 16, 59));
        when(submissionRepository.findByIdAndUserUsernameForUpdate(submissionId, "student"))
                .thenReturn(Optional.of(submission));
        for (ExamSnapshot.QuestionSnap question : snapshot.questions()) {
            when(questionRepository.getReferenceById(question.id()))
                    .thenReturn(Question.builder().id(question.id()).build());
        }
        SubmitExamRequest request = request();
        request.setPartLogs(List.of(partTimeLog(clozePartId, 9000)));
        request.setAnswers(List.of(answer(correctId, "A")));

        service.submitExam(request, "student");

        ArgumentCaptor<PartTimeLog> logCaptor = ArgumentCaptor.forClass(PartTimeLog.class);
        verify(partTimeLogRepository).save(logCaptor.capture());
        assertEquals(60, logCaptor.getValue().getTimeSpentSeconds());
        assertNull(submission.getActivePart());
        assertNull(submission.getActivePartStartedAt());
        assertEquals(LocalDateTime.of(2026, 11, 7, 17, 0), submission.getSubmittedAt());
    }

    @Test
    void practiceReviewIncludesQuestionsWithoutStoredAnswerRows() {
        when(submissionRepository.findByIdAndUserUsernameAndModeAndSubmittedAtIsNotNull(
                submissionId, "student", "GENERAL_EXAM")).thenReturn(Optional.of(submission));
        when(subDetailRepository.findAnswersBySubmissionId(submissionId)).thenReturn(List.of());

        ExamResultResponse result = service.reviewPracticeSubmission(submissionId, "student");

        assertEquals(4, result.getDetails().size());
        assertTrue(result.getDetails().stream().allMatch(detail ->
                detail.getSelectedOpt() == null && Boolean.FALSE.equals(detail.getIsCorrect())));
    }

    @Test
    void reviewPracticeSubmissionReturnsNotFoundForUnownedOrUnsubmittedSubmission() {
        when(submissionRepository.findByIdAndUserUsernameAndModeAndSubmittedAtIsNotNull(
                submissionId, "student", "GENERAL_EXAM")).thenReturn(Optional.empty());

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.reviewPracticeSubmission(submissionId, "student"));

        assertEquals(404, exception.getStatusCode().value());
    }

    @Test
    void submittedPracticeExamIdsReturnsDistinctMatchingIds() {
        when(submissionRepository.findSubmittedPracticeExamIds("student", List.of(examId)))
                .thenReturn(List.of(examId));

        assertEquals(Set.of(examId),
                service.getSubmittedPracticeExamIds("student", List.of(examId)));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void mockReviewIncludesPartsOptionsAndAllLinkedVideos(boolean revealed) {
        exam.setAnswersRevealed(revealed);
        submission.setMode("MOCK");
        when(submissionRepository.findFirstByUserIdAndExamIdAndModeAndSubmittedAtIsNotNullOrderBySubmittedAtDesc(
                userId, examId, "MOCK")).thenReturn(Optional.of(submission));
        when(examSnapshotService.find(examId)).thenReturn(Optional.of(new ExamSnapshot(
                examId, "Mock", ExamType.MOCK, ExamStatus.PUBLISHED, 60, snapshot.parts(), snapshot.questions())));

        ExamResultResponse result = service.reviewMockExam(examId, "student");

        assertEquals(4, result.getTotalQuestions());
        assertEquals(2, result.getTotalCorrect());
        assertEquals(5.0, result.getScore());
        assertReviewContent(result);
        for (int i = 0; i < 4; i++) {
            ExamResultResponse.QuestionResultDto detail = result.getDetails().get(i);
            assertEquals("A", detail.getCorrectOpt());
            assertEquals("Explanation", detail.getExplanation());
            if (i < 3) {
                assertNotNull(detail.getRelatedVideo());
                assertEquals(videoId, detail.getRelatedVideo().getVideoId());
                assertEquals("Video", detail.getRelatedVideo().getVideoTitle());
                assertEquals("https://example.com/video", detail.getRelatedVideo().getVideoUrl());
            } else {
                assertNull(detail.getRelatedVideo());
            }
        }
        assertTrue(result.getDetails().get(0).getIsCorrect());
        assertFalse(result.getDetails().get(1).getIsCorrect());
        assertNull(result.getDetails().get(2).getSelectedOpt());
    }

    private void assertReviewContent(ExamResultResponse result) {
        JsonNode json = JsonMapper.builder().build().valueToTree(result);
        assertEquals(2, json.get("parts").size());
        assertEquals(clozePartId.toString(), json.get("parts").get(0).get("partId").asText());
        assertEquals("Cloze", json.get("parts").get(0).get("partName").asText());
        assertEquals("CLOZE_TEST", json.get("parts").get(0).get("partType").asText());
        assertEquals(1, json.get("parts").get(0).get("orderIndex").asInt());
        assertEquals("Cloze passage", json.get("parts").get(0).get("passageText").asText());
        assertEquals(grammarPartId.toString(), json.get("parts").get(1).get("partId").asText());
        assertTrue(json.get("parts").get(1).get("passageText").isNull());
        for (int i = 0; i < 4; i++) {
            JsonNode detail = json.get("details").get(i);
            assertEquals("Question", detail.get("content").asText());
            assertEquals((i < 2 ? clozePartId : grammarPartId).toString(), detail.get("partId").asText());
            assertEquals("Option A", detail.get("optA").asText());
            assertEquals("Option B", detail.get("optB").asText());
            assertEquals("Option C", detail.get("optC").asText());
            assertEquals("Option D", detail.get("optD").asText());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"GENERAL_EXAM", "MOCK"})
    void submitIncludesPartsAndOptionsForNewSubmission(String mode) {
        submission.setMode(mode);
        submission.setStartedAt(LocalDateTime.now());
        when(submissionRepository.findByIdAndUserUsernameForUpdate(submissionId, "student"))
                .thenReturn(Optional.of(submission));
        for (ExamSnapshot.QuestionSnap question : snapshot.questions()) {
            when(questionRepository.getReferenceById(question.id()))
                    .thenReturn(Question.builder().id(question.id()).build());
        }
        SubmitExamRequest request = request();
        request.setAnswers(List.of(answer(correctId, "A"), answer(incorrectId, "B"),
                answer(noVideoId, "A")));

        ExamResultResponse result = service.submitExam(request, "student");

        assertReviewContent(result);
        assertEquals(2, result.getTotalCorrect());
        assertEquals(5.0, result.getScore());
        assertEquals(LocalDateTime.of(2026, 11, 7, 17, 0), submission.getSubmittedAt());
        assertEquals(7 * 60 * 60, result.getSubmittedAt().getOffset().getTotalSeconds());
        assertEquals("A", result.getDetails().get(0).getSelectedOpt());
        assertEquals("A", result.getDetails().get(0).getCorrectOpt());
        assertEquals("Explanation", result.getDetails().get(0).getExplanation());
        assertNull(result.getDetails().get(0).getRelatedVideo());
        assertNotNull(result.getDetails().get(1).getRelatedVideo());
        assertNotNull(result.getDetails().get(2).getRelatedVideo());
        verify(submissionRepository).save(submission);
        verify(subDetailRepository).saveAll(anyList());
    }

    @ParameterizedTest
    @ValueSource(strings = {"GENERAL_EXAM", "MOCK"})
    void resubmissionIncludesPartsAndOptionsWithoutRegrading(String mode) {
        submission.setMode(mode);
        submission.setSubmittedAt(LocalDateTime.now());
        when(submissionRepository.findByIdAndUserUsernameForUpdate(submissionId, "student"))
                .thenReturn(Optional.of(submission));

        ExamResultResponse result = service.submitExam(request(), "student");

        assertReviewContent(result);
        assertEquals(2, result.getTotalCorrect());
        assertNull(result.getDetails().get(0).getRelatedVideo());
        assertNotNull(result.getDetails().get(1).getRelatedVideo());
        verify(submissionRepository, never()).save(any());
        verify(subDetailRepository, never()).saveAll(anyList());
    }

    @Test
    void homeworkSubmissionReturnsOptionsWithoutParts() {
        submission.setMode("HOMEWORK");
        submission.setSubmittedAt(LocalDateTime.now());
        when(submissionRepository.findByIdAndUserUsernameForUpdate(submissionId, "student"))
                .thenReturn(Optional.of(submission));
        ExamSnapshot.QuestionSnap question = question(correctId, 1, null, null, null);
        when(examSnapshotService.find(examId)).thenReturn(Optional.of(new ExamSnapshot(
                examId, "Homework", ExamType.HOMEWORK, ExamStatus.PUBLISHED, null, List.of(), List.of(question))));

        JsonNode json = JsonMapper.builder().build().valueToTree(service.submitHomework(request(), "student"));

        assertTrue(json.get("parts").isEmpty());
        JsonNode detail = json.get("details").get(0);
        assertFalse(detail.has("partId"));
        assertEquals("Option A", detail.get("optA").asText());
        assertEquals("Option B", detail.get("optB").asText());
        assertEquals("Option C", detail.get("optC").asText());
        assertEquals("Option D", detail.get("optD").asText());
    }

    @Test
    void guestSubmissionIncludesAllRelatedVideoTitlesWithoutExposingVideoUrls() {
        SubmitExamRequest request = request();
        request.setAnswers(List.of(answer(incorrectId, "B")));

        ExamResultResponse result = service.gradeGuest(snapshot, List.of(clozePartId, grammarPartId),
                LocalDateTime.of(2026, 11, 7, 16, 0), LocalDateTime.of(2026, 11, 7, 16, 30),
                request, List.of(), Set.of(videoId));

        ExamResultResponse.QuestionResultDto incorrectQuestion = result.getDetails().get(1);
        assertEquals(2, incorrectQuestion.getRelatedVideos().size());
        assertEquals(List.of("Video", "Second video"),
                incorrectQuestion.getRelatedVideos().stream()
                        .map(ExamResultResponse.RelatedVideoDto::getVideoTitle).toList());
        assertEquals(List.of(true, false),
                incorrectQuestion.getRelatedVideos().stream()
                        .map(ExamResultResponse.RelatedVideoDto::isAccessible).toList());
        assertTrue(incorrectQuestion.getRelatedVideos().stream()
                .allMatch(video -> video.getVideoUrl() == null));
    }

    private SubmitExamRequest request() {
        SubmitExamRequest request = new SubmitExamRequest();
        request.setSubmissionId(submissionId);
        request.setExamId(examId);
        return request;
    }

    private SubmitExamRequest.UserAnswerDto answer(UUID questionId, String selectedOpt) {
        SubmitExamRequest.UserAnswerDto answer = new SubmitExamRequest.UserAnswerDto();
        answer.setQuestionId(questionId);
        answer.setSelectedOpt(selectedOpt);
        return answer;
    }

    private SubmitExamRequest.PartTimeLogDto partTimeLog(UUID partId, int timeSpentSeconds) {
        SubmitExamRequest.PartTimeLogDto log = new SubmitExamRequest.PartTimeLogDto();
        log.setPartId(partId);
        log.setTimeSpentSeconds(timeSpentSeconds);
        return log;
    }

    @Test
    void homeworkReviewIncludesOptionsAndOmitsVideos() {
        ExamSnapshot.VideoSnap video = new ExamSnapshot.VideoSnap(videoId, "Video", "https://example.com/video");
        when(examSnapshotService.find(examId)).thenReturn(Optional.of(new ExamSnapshot(
                examId, "Homework", ExamType.HOMEWORK, ExamStatus.PUBLISHED, null, List.of(), List.of(
                question(correctId, 1, null, null, video),
                question(incorrectId, 2, null, null, video),
                question(unansweredId, 3, null, null, video),
                question(noVideoId, 4, null, null, null)))));
        when(submissionRepository.findFirstByUserIdAndExamIdAndModeAndSubmittedAtIsNotNullOrderBySubmittedAtDesc(
                userId, examId, "HOMEWORK")).thenReturn(Optional.of(submission));

        HomeworkReviewResponse result = service.reviewLatestHomework(examId, "student");

        assertEquals(2, result.totalCorrect());
        assertEquals(5.0, result.score());
        JsonNode json = JsonMapper.builder().build().valueToTree(result);
        assertFalse(json.has("parts"));
        assertEquals(4, json.get("details").size());
        for (JsonNode detail : json.get("details")) {
            assertFalse(detail.has("partId"));
            assertFalse(detail.has("relatedVideo"));
            assertFalse(detail.has("related_video"));
            assertEquals("Question", detail.get("content").asText());
            assertEquals("Option A", detail.get("optA").asText());
            assertEquals("Option B", detail.get("optB").asText());
            assertEquals("Option C", detail.get("optC").asText());
            assertEquals("Option D", detail.get("optD").asText());
            assertEquals("A", detail.get("correctOpt").asText());
            assertEquals("Explanation", detail.get("explanation").asText());
        }
        assertTrue(json.get("details").get(0).get("isCorrect").asBoolean());
        assertFalse(json.get("details").get(1).get("isCorrect").asBoolean());
        assertTrue(json.get("details").get(2).get("selectedOpt").isNull());
    }

    private ExamSnapshot.QuestionSnap question(UUID id, int order, UUID partId,
                                               PartType partType, ExamSnapshot.VideoSnap video) {
        return questionWithVideos(id, order, partId, partType, video == null ? List.of() : List.of(video));
    }

    private ExamSnapshot.QuestionSnap questionWithVideos(UUID id, int order, UUID partId,
                                                        PartType partType, List<ExamSnapshot.VideoSnap> videos) {
        return new ExamSnapshot.QuestionSnap(id, order, "Question", "Option A", "Option B", "Option C",
                "Option D", "A", "Explanation", partId, partType,
                videos.isEmpty() ? null : videos.get(0), videos);
    }
}
