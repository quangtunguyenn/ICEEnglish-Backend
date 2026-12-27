package com.ice.iceenglish.modules.submissions.dto;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** Tổng quan tiến bộ của một học sinh, gộp luyện đề và thi thử trong một lần gọi. */
public record StudentProgressResponse(long practicedExamCount, long mockExamCount, long submissionsThisWeek,
        List<RecentSubmission> recent, List<InProgressExam> inProgress, List<PartAccuracy> partAccuracy) {

    /** Sắp xếp mới nhất trước. */
    public record RecentSubmission(UUID submissionId, UUID examId, String examTitle, String mode,
            int totalCorrect, int totalQuestions, double score, OffsetDateTime submittedAt) {
    }

    /** Lượt làm chưa nộp và vẫn còn làm tiếp được. */
    public record InProgressExam(UUID examId, String examTitle, String mode, OffsetDateTime startedAt) {
    }

    /** Tỉ lệ đúng theo dạng bài, tính trên các lượt nộp gần nhất. */
    public record PartAccuracy(String partType, long answered, long correct) {
    }
}
