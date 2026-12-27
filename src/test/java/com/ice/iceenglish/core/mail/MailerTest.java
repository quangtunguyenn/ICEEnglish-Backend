package com.ice.iceenglish.core.mail;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MailerTest {

    @Test
    void massMailLeavesRoomForPasswordAndActivationMail() {
        Mailer mailer = new Mailer(new ObjectMapper(), "key", "ICE <hoc@iceenglish.vn>", "", 20) {
            @Override
            protected void deliver(String json) {
            }
        };
        assertEquals(12, sent(mailer, Mailer.Priority.REMINDER));
        assertEquals(3, sent(mailer, Mailer.Priority.NORMAL));
        assertEquals(5, sent(mailer, Mailer.Priority.ESSENTIAL));
    }

    private static int sent(Mailer mailer, Mailer.Priority priority) {
        int sent = 0;
        while (mailer.send("a@example.com", Mail.about("Thử").title("Thử").build(), priority)) {
            sent++;
        }
        return sent;
    }
}
