package com.ice.iceenglish.modules.users.service;

import com.ice.iceenglish.core.text.SearchText;
import com.ice.iceenglish.modules.learning.repository.FavoriteVocabularyRepository;
import com.ice.iceenglish.modules.submissions.repository.PartTimeLogRepository;
import com.ice.iceenglish.modules.submissions.repository.SubDetailRepository;
import com.ice.iceenglish.modules.submissions.repository.SubmissionRepository;
import com.ice.iceenglish.modules.users.dto.StudentResponse;
import com.ice.iceenglish.modules.users.entity.User;
import com.ice.iceenglish.modules.users.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class StudentManagementService {
    private final UserRepository repository;
    private final SubDetailRepository subDetails;
    private final PartTimeLogRepository partTimeLogs;
    private final SubmissionRepository submissions;
    private final FavoriteVocabularyRepository favorites;

    @Transactional(readOnly = true)
    public List<StudentResponse> list(Boolean isActive, String keyword) {
        String normalized = SearchText.normalize(keyword);
        return repository.findAllStudents().stream()
                .filter(user -> isActive == null || isActive.equals(user.getIsActive()))
                .filter(user -> normalized.isEmpty() || SearchText.normalize(user.getFullName()).contains(normalized))
                .map(StudentResponse::from)
                .toList();
    }

    @Transactional
    public StudentResponse setActive(UUID id, Boolean isActive) {
        if (isActive == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "isActive là bắt buộc.");
        }
        User user = repository.findStudentById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy học sinh."));
        user.setIsActive(isActive);
        return StudentResponse.from(user);
    }

    @Transactional
    public void delete(UUID id) {
        User user = repository.findStudentByIdForUpdate(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy học sinh."));
        deleteWithWork(user);
    }

    /** Xóa tài khoản cùng bài làm và từ yêu thích. Gọi trong transaction đã khóa tài khoản. */
    public void deleteWithWork(User user) {
        UUID id = user.getId();
        subDetails.deleteBySubmissionUserId(id);
        partTimeLogs.deleteBySubmissionUserId(id);
        submissions.deleteByUserId(id);
        favorites.deleteByUserId(id);
        repository.delete(user);
        repository.flush();
    }
}
