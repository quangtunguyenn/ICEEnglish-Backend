package com.ice.iceenglish.core.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.server.ResponseStatusException;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/**
 * Từ chối phần thân quá lớn trước khi nó vào bộ nhớ: máy chủ chỉ có 200 MB heap mà các API công khai đọc cả phần thân
 * rồi mới kiểm tra. Chạy sau Spring Security để người chưa đăng nhập bị chặn trước và câu trả lời 413 vẫn có CORS.
 */
@Component
@Order(0)
public class BodyLimitFilter extends OncePerRequestFilter {

    static final int EVENTS_BYTES = 4 * 1024;
    static final int DEFAULT_BYTES = 2 * 1024 * 1024;
    private static final String TOO_LARGE = "Dữ liệu gửi lên quá lớn.";

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // Chỉ quản trị viên qua được Spring Security ở đây; họ nạp ảnh và nội dung lớn.
        return request.getRequestURI().startsWith("/api/v1/admin/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        int limit = "/api/v1/events".equals(request.getRequestURI()) ? EVENTS_BYTES : DEFAULT_BYTES;
        long declared = request.getContentLengthLong();
        if (declared > limit) {
            response.setStatus(HttpStatus.CONTENT_TOO_LARGE.value());
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write("{\"status\":413,\"error\":\"Content Too Large\",\"message\":\"" + TOO_LARGE + "\"}");
            return;
        }
        // Có Content-Length thì Tomcat không đưa quá số đó; chỉ phần thân gửi từng khúc mới phải đếm.
        chain.doFilter(declared >= 0 ? request : new CountedRequest(request, limit), response);
    }

    private static final class CountedRequest extends HttpServletRequestWrapper {
        private final int limit;
        private ServletInputStream counted;

        CountedRequest(HttpServletRequest request, int limit) {
            super(request);
            this.limit = limit;
        }

        @Override
        public ServletInputStream getInputStream() throws IOException {
            if (counted == null) {
                counted = new CountedStream(super.getInputStream(), limit);
            }
            return counted;
        }

        @Override
        public BufferedReader getReader() throws IOException {
            String encoding = getCharacterEncoding();
            return new BufferedReader(new InputStreamReader(getInputStream(),
                    encoding == null ? StandardCharsets.UTF_8 : Charset.forName(encoding)));
        }
    }

    private static final class CountedStream extends ServletInputStream {
        private final ServletInputStream body;
        private long left;

        CountedStream(ServletInputStream body, int limit) {
            this.body = body;
            this.left = limit;
        }

        @Override
        public int read() throws IOException {
            int value = body.read();
            if (value >= 0) {
                count(1);
            }
            return value;
        }

        @Override
        public int read(byte[] target, int offset, int length) throws IOException {
            int read = body.read(target, offset, length);
            if (read > 0) {
                count(read);
            }
            return read;
        }

        private void count(int bytes) {
            left -= bytes;
            if (left < 0) {
                // Không dùng IOException: bộ đọc JSON sẽ đổi nó thành lỗi 400.
                throw new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE, TOO_LARGE);
            }
        }

        @Override
        public boolean isFinished() {
            return body.isFinished();
        }

        @Override
        public boolean isReady() {
            return body.isReady();
        }

        @Override
        public void setReadListener(ReadListener listener) {
            body.setReadListener(listener);
        }
    }
}
