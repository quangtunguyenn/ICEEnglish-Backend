package com.ice.iceenglish.modules.campaign;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/** Nhận ra cùng một trường dù học sinh gõ "thpt bến cát", "Ben Cat" hay "Trường Bến Cát". */
final class SchoolNames {

    /** Theo kế hoạch tuyển sinh lớp 10 năm học 2024-2025 của Sở GDĐT Bình Dương: 30 trường công lập, rồi các trường tư thục. */
    static final List<String> KNOWN = List.of(
            "Chuyên Hùng Vương", "Võ Minh Đức", "An Mỹ", "Bình Phú", "Nguyễn Đình Chiểu", "Trịnh Hoài Đức", "Nguyễn Trãi",
            "Trần Văn Ơn", "Dĩ An", "Nguyễn An Ninh", "Bình An", "Tân Phước Khánh", "Thái Hòa", "Huỳnh Văn Nghệ",
            "Thường Tân", "Lê Lợi", "Tân Bình", "Phước Hòa", "Phước Vĩnh", "Nguyễn Huệ", "Tây Sơn", "Bến Cát", "Tây Nam",
            "Bàu Bàng", "Thanh Tuyền", "Dầu Tiếng", "Minh Hòa", "Long Hòa", "Nguyễn Thị Minh Khai", "Lý Thái Tổ",
            "Nguyễn Khuyến", "Pétrus Ký", "Ngô Thời Nhiệm", "Việt Anh", "Việt Anh 2", "Việt Anh 3", "Đức Trí",
            "Phan Chu Trinh", "Marie Curie");

    private SchoolNames() {
    }

    static String key(String name) {
        String plain = Normalizer.normalize(name == null ? "" : name, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT).replace('đ', 'd').replaceAll("[^a-z0-9]+", " ").trim();
        return plain.replaceFirst("^(?:(?:truong|trung hoc pho thong|thpt|thcs|th|chuyen) )+", "").replace(" ", "");
    }

    /** Tên chuẩn của trường, ưu tiên danh sách ICE đang dùng; {@code null} khi không nhận ra. */
    static String match(String name, List<String> listed) {
        String key = key(name);
        return key.isEmpty() ? null : Stream.concat(listed.stream(), KNOWN.stream())
                .filter(school -> key(school).equals(key)).findFirst().orElse(null);
    }

    /** Các trường nhận ra được ngoài danh sách ICE đang dùng, để học sinh chọn thay vì gõ. */
    static List<String> others(List<String> listed) {
        List<String> keys = listed.stream().map(SchoolNames::key).toList();
        return KNOWN.stream().filter(school -> !keys.contains(key(school))).toList();
    }
}
