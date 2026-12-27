package com.ice.iceenglish.modules.images;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@RestController
@RequestMapping("/api/v1/admin/images")
@PreAuthorize("hasAnyAuthority('ADMIN','ROLE_ADMIN')")
@RequiredArgsConstructor
public class ImageAdminController {

    public record TicketRequest(String fileName) {
    }

    private final ImageStore store;
    private final ImageUsage usage;

    @GetMapping
    public ImageStore.Page list(@RequestParam(required = false) String cursor) {
        return store.list(cursor);
    }

    @PostMapping("/ticket")
    public ImageStore.Ticket ticket(@RequestBody TicketRequest request) {
        return store.ticket(request.fileName());
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@RequestParam String id) {
        List<String> places = ImageStore.isId(id) ? usage.of(id) : List.of();
        if (!places.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Ảnh đang được dùng ở: " + String.join(", ", places) + ". Bạn đổi ảnh ở đó trước rồi hãy xóa.");
        }
        store.delete(id);
    }
}
