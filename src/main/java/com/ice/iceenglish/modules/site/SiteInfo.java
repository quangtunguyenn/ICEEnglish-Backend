package com.ice.iceenglish.modules.site;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/** Thông tin quản trị viên tự điền. Trường trống nghĩa là chưa có và website không hiện mục đó. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SiteInfo(Teacher teacher, String schedule, String openingDate, String trial, String notice, String zalo,
        String address, String legalName, Bank bank, String googleClientId, String notifyEmail, Campaign campaign,
        String refund) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Teacher(String name, String bio) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Bank(String bin, String name, String accountNumber, String accountName) {
    }

    /** Chuỗi "Giả sử": tắt được bất cứ lúc nào, đổi danh sách trường, đặt đoạn thầy chữa đề thật ở trang chủ. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Campaign(Boolean off, List<String> schools, String lessonVideo) {
    }

    static SiteInfo empty() {
        return new SiteInfo(null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    /** Bản cho mọi người xem: bỏ địa chỉ email nội bộ nhận thông báo. */
    SiteInfo forVisitors() {
        return new SiteInfo(teacher, schedule, openingDate, trial, notice, zalo, address, legalName, bank,
                googleClientId, null, campaign, refund);
    }
}
