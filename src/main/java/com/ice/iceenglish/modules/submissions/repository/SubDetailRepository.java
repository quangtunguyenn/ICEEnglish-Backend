package com.ice.iceenglish.modules.submissions.repository;

import com.ice.iceenglish.modules.exams.enums.PartType;
import com.ice.iceenglish.modules.submissions.dto.SubmissionAnswer;
import com.ice.iceenglish.modules.submissions.entity.SubDetail;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface SubDetailRepository extends JpaRepository<SubDetail, UUID> {

    // Lấy danh sách chi tiết đáp án đã chọn theo lượt thi (Submission)
    List<SubDetail> findBySubmissionId(UUID submissionId);

    @Modifying
    @Query("delete from SubDetail d where d.submission.id in "
            + "(select s.id from Submission s where s.exam.id in :examIds)")
    int deleteBySubmissionExamIds(@Param("examIds") List<UUID> examIds);

    @Modifying
    @Query("delete from SubDetail d where d.submission.id in "
            + "(select s.id from Submission s where s.user.id = :userId)")
    int deleteBySubmissionUserId(@Param("userId") UUID userId);

    /** Chỉ đọc đáp án đã chọn (không nạp entity câu hỏi); nội dung câu hỏi lấy từ ExamSnapshot. */
    @Query("SELECT new com.ice.iceenglish.modules.submissions.dto.SubmissionAnswer("
            + "d.question.id, d.selectedOpt, d.isCorrect) FROM SubDetail d WHERE d.submission.id = :submissionId")
    List<SubmissionAnswer> findAnswersBySubmissionId(@Param("submissionId") UUID submissionId);

    @Query("select d.question.id as questionId, d.selectedOpt as selectedOpt, "
            + "d.isCorrect as correct from SubDetail d where d.submission.id in :submissionIds")
    List<MockQuestionAnswerData> findMockQuestionAnswerDataBySubmissionIds(
            @Param("submissionIds") List<UUID> submissionIds);

    @Query("select p.partType as partType, count(d) as answered, "
            + "sum(case when d.isCorrect = true then 1 else 0 end) as correct "
            + "from SubDetail d join d.question q join q.part p "
            + "where d.submission.id in :submissionIds group by p.partType")
    List<PartAccuracyData> findPartAccuracyBySubmissionIds(@Param("submissionIds") List<UUID> submissionIds);

    interface PartAccuracyData {
        PartType getPartType();
        Long getAnswered();
        Long getCorrect();
    }

    interface MockQuestionAnswerData {
        UUID getQuestionId();
        String getSelectedOpt();
        Boolean getCorrect();
    }
}