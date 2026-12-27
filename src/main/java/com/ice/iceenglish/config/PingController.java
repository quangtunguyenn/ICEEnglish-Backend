package com.ice.iceenglish.config;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Giữ backend thức trên Cloud Run. Tuyệt đối không truy vấn DB ở đây: ping định kỳ sẽ khiến Neon không bao giờ
 * tự ngủ và dùng hết số giờ miễn phí trong tháng.
 */
@RestController
public class PingController {
    @GetMapping("/api/v1/ping")
    public ResponseEntity<String> ping() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body("ok");
    }
}
