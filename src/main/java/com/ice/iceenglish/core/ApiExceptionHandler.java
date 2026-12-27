package com.ice.iceenglish.core;

import com.ice.iceenglish.modules.exams.exception.ApiError;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/** Trả thông báo lỗi dễ hiểu cho các phần tài khoản, tự học, ghi danh, cài đặt trang, kho ảnh và chiến dịch. */
@RestControllerAdvice(basePackages = {
        "com.ice.iceenglish.modules.account",
        "com.ice.iceenglish.modules.study",
        "com.ice.iceenglish.modules.enrollment",
        "com.ice.iceenglish.modules.site",
        "com.ice.iceenglish.modules.images",
        "com.ice.iceenglish.modules.campaign"
})
public class ApiExceptionHandler {

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ApiError> status(ResponseStatusException exception) {
        HttpStatus status = HttpStatus.valueOf(exception.getStatusCode().value());
        return ResponseEntity.status(status).body(ApiError.of(status, exception.getReason(), List.of()));
    }
}
