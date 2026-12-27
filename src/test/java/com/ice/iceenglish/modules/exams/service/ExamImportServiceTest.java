package com.ice.iceenglish.modules.exams.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ice.iceenglish.core.cache.CacheRegistry;
import com.ice.iceenglish.modules.exams.entity.Exam;
import com.ice.iceenglish.modules.exams.enums.ExamType;
import com.ice.iceenglish.modules.exams.exception.ExamImportException;
import com.ice.iceenglish.modules.exams.repository.ExamPartRepository;
import com.ice.iceenglish.modules.exams.repository.ExamRepository;
import com.ice.iceenglish.modules.videos.entity.Video;
import com.ice.iceenglish.modules.videos.repository.VideoRepository;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ExamImportServiceTest {

    @Test
    void importsJsonWithShufflePartsAndEvictsContentCaches() {
        ExamRepository exams = mock(ExamRepository.class);
        CacheRegistry caches = mock(CacheRegistry.class);
        ExamImportValidator validator = mock(ExamImportValidator.class);
        when(validator.validate(any())).thenReturn(new ExamImportValidator.Report(
                java.util.List.of(), java.util.List.of()));
        AtomicReference<Exam> savedExam = new AtomicReference<>();
        when(exams.save(any(Exam.class))).thenAnswer(invocation -> {
            Exam exam = invocation.getArgument(0);
            savedExam.set(exam);
            return exam;
        });
        ExamService service = new ExamService(
                exams, mock(ExamPartRepository.class), mock(VideoRepository.class), validator,
                new ObjectMapper(), caches, mock(PlatformTransactionManager.class));
        MockMultipartFile file = new MockMultipartFile("file", "exam.json", "application/json", """
                {
                  "exam": {
                    "title": "Mock exam",
                    "exam_type": "MOCK",
                    "duration_minutes": 50,
                    "shuffle_parts": true
                  },
                  "parts": [{
                    "part_name": "Grammar",
                    "part_type": "GRAMMAR",
                    "order_index": 1,
                    "questions": [{
                      "order_index": 1,
                      "content": "Choose one.",
                      "opt_a": "A",
                      "opt_b": "B",
                      "opt_c": "C",
                      "opt_d": "D",
                      "correct_opt": "A"
                    }]
                  }]
                }
                """.getBytes(java.nio.charset.StandardCharsets.UTF_8));

        service.importExam(file, ExamType.MOCK, "teacher");

        assertTrue(savedExam.get().isShuffleParts());
        assertNull(savedExam.get().getParts().get(0).getRecommendedTimeSeconds());
        verify(caches).evictAllAfterCommit();
    }

    @Test
    void storesTheRecommendedTimeProvidedByTheImport() {
        ExamRepository exams = mock(ExamRepository.class);
        CacheRegistry caches = mock(CacheRegistry.class);
        ExamImportValidator validator = mock(ExamImportValidator.class);
        when(validator.validate(any())).thenReturn(new ExamImportValidator.Report(
                java.util.List.of(), java.util.List.of()));
        AtomicReference<Exam> savedExam = new AtomicReference<>();
        when(exams.save(any(Exam.class))).thenAnswer(invocation -> {
            Exam exam = invocation.getArgument(0);
            savedExam.set(exam);
            return exam;
        });
        ExamService service = new ExamService(
                exams, mock(ExamPartRepository.class), mock(VideoRepository.class), validator,
                new ObjectMapper(), caches, mock(PlatformTransactionManager.class));
        MockMultipartFile file = new MockMultipartFile("file", "exam.json", "application/json", """
                {
                  "exam_title": "Practice",
                  "parts": [{
                    "part_name": "Cloze",
                    "part_type": "CLOZE_TEST",
                    "recommended_time_seconds": 240,
                    "passage_text": "Passage",
                    "order_index": 1,
                    "questions": [{
                      "order_index": 1,
                      "content": "Choose one.",
                      "opt_a": "A",
                      "opt_b": "B",
                      "opt_c": "C",
                      "opt_d": "D",
                      "correct_opt": "A"
                    }]
                  }]
                }
                """.getBytes(java.nio.charset.StandardCharsets.UTF_8));

        service.importExam(file, ExamType.GENERAL_EXAM, "teacher");

        assertEquals(240, savedExam.get().getParts().get(0).getRecommendedTimeSeconds());
    }

    @Test
    void importsFillInClozeWithFiveMinuteRecommendation() {
        ExamRepository exams = mock(ExamRepository.class);
        AtomicReference<Exam> savedExam = new AtomicReference<>();
        when(exams.save(any(Exam.class))).thenAnswer(invocation -> {
            Exam exam = invocation.getArgument(0);
            savedExam.set(exam);
            return exam;
        });
        ExamService service = new ExamService(
                exams, mock(ExamPartRepository.class), mock(VideoRepository.class), new ExamImportValidator(),
                new ObjectMapper(), mock(CacheRegistry.class), mock(PlatformTransactionManager.class));
        String json = """
                {
                  "exam": { "title": "Mock exam", "duration_minutes": 50 },
                  "parts": [{
                    "part_name": "Fill in the sentence",
                    "part_type": "FILLIN_CLOZE",
                    "passage_text": "Passage",
                    "recommended_time_seconds": %s,
                    "order_index": 1,
                    "questions": [{
                      "order_index": 1,
                      "content": "Choose one.",
                      "opt_a": "A", "opt_b": "B", "opt_c": "C", "opt_d": "D",
                      "correct_opt": "A"
                    }]
                  }]
                }
                """;

        service.importExam(new MockMultipartFile("file", "exam.json", "application/json",
                json.formatted("300").getBytes(java.nio.charset.StandardCharsets.UTF_8)), ExamType.MOCK, "teacher");
        assertEquals(300, savedExam.get().getParts().get(0).getRecommendedTimeSeconds());

        ExamImportException error = assertThrows(ExamImportException.class, () ->
                service.importExam(new MockMultipartFile("file", "exam.json", "application/json",
                        json.formatted("420").getBytes(java.nio.charset.StandardCharsets.UTF_8)), ExamType.MOCK, "teacher"));
        assertTrue(error.getErrors().stream().anyMatch(message ->
                message.contains("recommended_time_seconds") && message.contains("300")));

        service.importExam(new MockMultipartFile("file", "exam.json", "application/json",
                json.formatted("null").getBytes(java.nio.charset.StandardCharsets.UTF_8)), ExamType.MOCK, "teacher");
        assertNull(savedExam.get().getParts().get(0).getRecommendedTimeSeconds());
    }

    @Test
    void importsMultipleRelatedVideosForAQuestion() {
        ExamRepository exams = mock(ExamRepository.class);
        VideoRepository videos = mock(VideoRepository.class);
        CacheRegistry caches = mock(CacheRegistry.class);
        ExamImportValidator validator = mock(ExamImportValidator.class);
        when(validator.validate(any())).thenReturn(new ExamImportValidator.Report(List.of(), List.of()));
        AtomicReference<Exam> savedExam = new AtomicReference<>();
        when(exams.save(any(Exam.class))).thenAnswer(invocation -> {
            Exam exam = invocation.getArgument(0);
            savedExam.set(exam);
            return exam;
        });
        UUID firstId = UUID.randomUUID();
        UUID secondId = UUID.randomUUID();
        Video firstVideo = Video.builder().id(firstId).title("First").videoUrl("https://example.com/1").build();
        Video secondVideo = Video.builder().id(secondId).title("Second").videoUrl("https://example.com/2").build();
        when(videos.findById(firstId)).thenReturn(Optional.of(firstVideo));
        when(videos.findById(secondId)).thenReturn(Optional.of(secondVideo));
        ExamService service = new ExamService(
                exams, mock(ExamPartRepository.class), videos, validator,
                new ObjectMapper(), caches, mock(PlatformTransactionManager.class));
        MockMultipartFile file = new MockMultipartFile("file", "exam.json", "application/json", """
                {
                  "exam_title": "Practice",
                  "parts": [{
                    "part_name": "Grammar",
                    "part_type": "GRAMMAR",
                    "order_index": 1,
                    "questions": [{
                      "order_index": 1,
                      "content": "Choose one.",
                      "opt_a": "A",
                      "opt_b": "B",
                      "opt_c": "C",
                      "opt_d": "D",
                      "correct_opt": "A",
                      "related_video_ids": ["%s", "%s"]
                    }]
                  }]
                }
                """.formatted(firstId, secondId).getBytes(java.nio.charset.StandardCharsets.UTF_8));

        service.importExam(file, ExamType.GENERAL_EXAM, "teacher");

        assertEquals(List.of(firstVideo, secondVideo),
                savedExam.get().getParts().get(0).getQuestions().get(0).getRelatedVideos());
    }
}
