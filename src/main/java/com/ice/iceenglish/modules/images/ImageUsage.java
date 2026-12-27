package com.ice.iceenglish.modules.images;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;

/** Tìm chỗ đang dùng một ảnh, để không xóa nhầm ảnh học sinh đang xem. */
@Component
@RequiredArgsConstructor
class ImageUsage {

    private record Place(String name, String sql) {
    }

    private static final List<Place> PLACES = List.of(
            new Place("ảnh giảng viên", "SELECT 1 FROM site_settings WHERE strpos(teacher_photo_url, ?) > 0"),
            new Place("bài đọc hiểu", """
                    SELECT 1 FROM reading_blogs WHERE strpos(concat_ws(' ', cover_image_url, passage_blocks::text), ?) > 0"""),
            new Place("đề thi", """
                    SELECT 1 FROM exam_parts WHERE strpos(concat_ws(' ', passage_text, translate), ?) > 0"""),
            new Place("câu hỏi trong đề thi", """
                    SELECT 1 FROM questions
                    WHERE strpos(concat_ws(' ', content, opt_a, opt_b, opt_c, opt_d, explanation), ?) > 0"""),
            new Place("chiến dịch hằng tuần", "SELECT 1 FROM campaign_rounds WHERE strpos(content, ?) > 0"));

    private final JdbcTemplate jdbc;

    List<String> of(String id) {
        return PLACES.stream()
                .filter(place -> !jdbc.queryForList(place.sql() + " LIMIT 1", Integer.class, "/" + id + ".").isEmpty())
                .map(Place::name).toList();
    }
}
