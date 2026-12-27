package com.ice.iceenglish.modules.images;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.net.http.HttpRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

class ImageStoreTest {

    private static final String SECRET = "bi-mat_1";

    /** Kho giả: ghi lại yêu cầu và trả lời đúng một mẫu, không gọi mạng. */
    private static class FakeStore extends ImageStore {
        final List<HttpRequest> requests = new ArrayList<>();
        int status = 200;
        String body = "{}";

        FakeStore() {
            super(new ObjectMapper(), " ice-anh ", "123456", SECRET);
        }

        @Override
        protected Reply call(HttpRequest request) throws IOException {
            requests.add(request);
            if (status == 0) throw new IOException("mất mạng");
            return new Reply(status, body);
        }
    }

    @Test
    void signsExactlyLikeTheExampleInCloudinaryDocumentation() {
        assertEquals("bfd09f95f331f558cbd1320e67aa8d488770583e", ImageStore.sign(Map.of(
                "timestamp", "1315060510", "public_id", "sample_image", "eager", "w_400,h_300,c_pad|w_260,h_200,c_crop"), "abcd"));
    }

    @Test
    void ticketSignsEveryFieldAndNeverRevealsTheSecret() {
        ImageStore.Ticket ticket = new FakeStore().ticket("Đề số 1 - Biển báo.PNG");
        assertEquals("https://api.cloudinary.com/v1_1/ice-anh/image/upload", ticket.uploadUrl());
        assertTrue(ticket.fields().get("public_id").matches("ice/\\d{10}-de-so-1-bien-bao-[0-9a-f]{8}"), ticket.toString());
        assertFalse(ticket.toString().contains(SECRET));
        Map<String, String> signed = new TreeMap<>(ticket.fields());
        String signature = signed.remove("signature");
        assertEquals("123456", signed.remove("api_key"));
        assertEquals(ImageStore.sign(signed, SECRET), signature);
        assertTrue(ImageStore.isId(new FakeStore().ticket(null).fields().get("public_id")));
        assertTrue(ImageStore.isId(new FakeStore().ticket("x".repeat(300) + ".jpg").fields().get("public_id")));
    }

    @Test
    void staysOffWhenAKeyIsMissingOrStillAPlaceholder() {
        for (String[] keys : new String[][] { { "", "", "" }, { "ice-anh", "123456", "" }, { "ice-anh", "<your_api_key>", "abc" } }) {
            ImageStore store = new ImageStore(new ObjectMapper(), keys[0], keys[1], keys[2]);
            assertFalse(store.isEnabled());
            assertNull(store.ownUrlOrNull(""));
            assertEquals(409, status(() -> store.ticket("a.png")));
            assertEquals(409, status(() -> store.list(null)));
        }
    }

    @Test
    void listsImagesAndPassesTheCursorOn() {
        FakeStore store = new FakeStore();
        store.body = """
                {"resources":[{"public_id":"ice/1-a-b","secure_url":"https://res.cloudinary.com/ice-anh/image/upload/v1/ice/1-a-b.webp",
                "width":800,"height":600,"bytes":52000,"created_at":"2026-12-28T03:00:00Z"}],"next_cursor":"c+1"}""";
        ImageStore.Page page = store.list("a&b");
        assertEquals("c+1", page.next());
        assertEquals(800, page.images().get(0).width());
        assertEquals("https://api.cloudinary.com/v1_1/ice-anh/resources/image/upload?prefix=ice%2F&max_results=30&next_cursor=a%26b",
                store.requests.get(0).uri().toString());
        store.body = "{\"resources\":[]}";
        assertNull(store.list(null).next());
    }

    @Test
    void deletesOnlyIceImagesAndExplainsFailures() {
        FakeStore store = new FakeStore();
        for (String bad : new String[] { null, "", "sample", "ice/../x", "ice/A" }) {
            assertEquals(400, status(() -> store.delete(bad)));
        }
        assertTrue(store.requests.isEmpty());
        store.body = "{\"result\":\"ok\"}";
        store.delete("ice/1-a");
        store.body = "{\"result\":\"not found\"}";
        store.delete("ice/1-a");
        assertEquals("https://api.cloudinary.com/v1_1/ice-anh/image/destroy", store.requests.get(0).uri().toString());
        store.body = "{\"result\":\"error\"}";
        assertEquals(502, status(() -> store.delete("ice/1-a")));
        store.status = 401;
        assertTrue(assertThrows(ResponseStatusException.class, () -> store.list(null)).getReason().contains("Render"));
        store.status = 0;
        assertEquals(502, status(() -> store.list(null)));
    }

    @Test
    void acceptsOnlyAddressesInsideTheIceFolder() {
        FakeStore store = new FakeStore();
        String own = "https://res.cloudinary.com/ice-anh/image/upload/v1767/ice/1-a.webp";
        assertEquals(own, store.ownUrlOrNull(own));
        assertNull(store.ownUrlOrNull(" "));
        for (String bad : new String[] { own.replace("ice-anh", "nguoi-la"), own.replace("https", "http"), own + "?x=1",
                own.replace("/ice/", "/khac/"), "https://evil.example/" + own, own.replace(".webp", ".svg") }) {
            assertEquals(400, status(() -> store.ownUrlOrNull(bad)), bad);
        }
    }

    private static int status(org.junit.jupiter.api.function.Executable action) {
        return assertThrows(ResponseStatusException.class, action).getStatusCode().value();
    }
}
