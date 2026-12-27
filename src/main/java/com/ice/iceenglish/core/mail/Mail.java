package com.ice.iceenglish.core.mail;

import org.springframework.web.util.HtmlUtils;

import java.util.ArrayList;
import java.util.List;

/** Một email đã dựng xong, có cả bản HTML và bản chữ thuần. */
public record Mail(String subject, String html, String text, String unsubscribeUrl) {

    public static Builder about(String subject) {
        return new Builder(subject);
    }

    /** Dựng thư từ các đoạn văn thường; mọi nội dung đều được mã hóa HTML nên tên học sinh không chèn được mã. */
    public static final class Builder {
        private final String subject;
        private final List<String> html = new ArrayList<>();
        private final List<String> text = new ArrayList<>();
        private String unsubscribeUrl;

        private Builder(String subject) {
            this.subject = subject;
        }

        public Builder title(String value) {
            html.add("<h1 style=\"margin:0 0 16px;font-size:24px;line-height:1.3;color:#09235c\">" + escape(value) + "</h1>");
            text.add(value);
            return this;
        }

        public Builder paragraph(String value) {
            html.add("<p style=\"margin:0 0 16px;font-size:16px;line-height:1.6;color:#2b3a5c\">" + escape(value) + "</p>");
            text.add(value);
            return this;
        }

        public Builder list(List<String> items) {
            StringBuilder block = new StringBuilder(
                    "<ul style=\"margin:0 0 16px;padding-left:20px;font-size:16px;line-height:1.7;color:#2b3a5c\">");
            items.forEach(item -> block.append("<li>").append(escape(item)).append("</li>"));
            html.add(block.append("</ul>").toString());
            text.add(String.join("\n", items.stream().map(item -> "- " + item).toList()));
            return this;
        }

        public Builder button(String label, String url) {
            html.add("<p style=\"margin:24px 0\"><a href=\"" + escape(url)
                    + "\" style=\"display:inline-block;padding:14px 26px;border-radius:12px;background:#fbb726;"
                    + "color:#09235c;font-size:16px;font-weight:700;text-decoration:none\">" + escape(label) + "</a></p>");
            text.add(label + ": " + url);
            return this;
        }

        public Builder small(String value) {
            html.add("<p style=\"margin:0 0 12px;font-size:14px;line-height:1.5;color:#5b6785\">" + escape(value) + "</p>");
            text.add(value);
            return this;
        }

        public Builder unsubscribe(String url) {
            unsubscribeUrl = url;
            html.add("<p style=\"margin:0;font-size:14px;line-height:1.5;color:#5b6785\">Không muốn nhận thư này nữa? "
                    + "<a href=\"" + escape(url) + "\" style=\"color:#1c4fc0\">Tắt thư tổng kết</a>.</p>");
            text.add("Tắt thư tổng kết: " + url);
            return this;
        }

        public Mail build() {
            String page = "<!doctype html><html lang=\"vi\"><body style=\"margin:0;padding:24px 12px;background:#eef3fc;"
                    + "font-family:Arial,Helvetica,sans-serif\"><div style=\"max-width:560px;margin:0 auto\">"
                    + "<p style=\"margin:0 0 14px;font-size:20px;font-weight:800;color:#09235c\">ICE English</p>"
                    + "<div style=\"padding:28px 24px;border-radius:16px;background:#ffffff\">" + String.join("", html)
                    + "</div><p style=\"margin:16px 4px 0;font-size:13px;color:#5b6785\">"
                    + "ICE English, luyện thi tiếng Anh tốt nghiệp THPT. https://iceenglish.vn</p></div></body></html>";
            return new Mail(subject, page, String.join("\n\n", text), unsubscribeUrl);
        }

        private static String escape(String value) {
            return HtmlUtils.htmlEscape(value == null ? "" : value, "UTF-8");
        }
    }
}
