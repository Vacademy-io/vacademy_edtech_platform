package vacademy.io.notification_service.features.login_link;

import org.junit.jupiter.api.Test;
import vacademy.io.notification_service.features.chatbot_flow.entity.NotificationTemplate;
import vacademy.io.notification_service.features.chatbot_flow.repository.NotificationTemplateRepository;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LoginLinkStamperTest {

    private static final String INSTITUTE = "inst-1";

    /** Codes for learners asha and ravi only; records every lookup. */
    private static class FakeStamper extends LoginLinkStamper {
        final List<List<String>> asked = new ArrayList<>();

        FakeStamper(NotificationTemplateRepository repo, String institutes) {
            super(null, repo, "notification_service", "http://auth", institutes);
        }

        @Override
        void fetch(String instituteId, List<String> usernames, Map<String, String> into) {
            asked.add(usernames);
            for (String u : usernames) {
                String lower = u.toLowerCase(Locale.ROOT);
                if (lower.equals("asha") || lower.equals("ravi.k@x.com")) {
                    into.put(instituteId + "|" + lower, "CODE-" + lower.replace("@", "_"));
                }
            }
        }
    }

    private final NotificationTemplateRepository repo = mock(NotificationTemplateRepository.class);

    @Test
    void emailLinksGetTheLearnersCode() {
        FakeStamper stamper = new FakeStamper(repo, "*");
        String html = "<a href=\"https://me.example.org/study-library/live-class/asha\">https://me.example.org/study-library/live-class/asha</a>"
                + " and https://learner.example.com/go/asha?x=1. Bye";

        String out = stamper.stampText(INSTITUTE, html, "email");

        assertEquals("<a href=\"https://me.example.org/study-library/live-class/asha?lc=CODE-asha\">"
                + "https://me.example.org/study-library/live-class/asha?lc=CODE-asha</a>"
                + " and https://learner.example.com/go/asha?x=1&lc=CODE-asha. Bye", out);
        assertEquals(1, stamper.asked.size(), "one lookup for the whole message");
    }

    @Test
    void encodedUsernamesAreLookedUpDecoded() {
        FakeStamper stamper = new FakeStamper(repo, "*");
        String out = stamper.stampText(INSTITUTE, "https://x.org/subscriptions/ravi.k%40x.com", "email");
        assertEquals("https://x.org/subscriptions/ravi.k%40x.com?lc=CODE-ravi.k_x.com", out);
    }

    @Test
    void linksThatAreNotLearnerLinksOrAlreadyCodedAreLeftAlone() {
        FakeStamper stamper = new FakeStamper(repo, "*");
        String html = "https://x.org/go/asha?lc=OLD https://x.org/study-library/live-class/feedback?scheduleId=1 "
                + "https://golang.org/go/doc/install https://x.org/go/stranger https://x.org/dashboard";
        assertEquals(html, stamper.stampText(INSTITUTE, html, "email"));
    }

    @Test
    void nothingChangesForAnInstituteThatIsNotOn() {
        FakeStamper stamper = new FakeStamper(repo, "other-institute");
        String html = "https://x.org/go/asha";
        assertSame(html, stamper.stampText(INSTITUTE, html, "email"));
        assertEquals(List.of(), stamper.asked);
    }

    private NotificationTemplate template(String body, String buttons) {
        NotificationTemplate t = new NotificationTemplate();
        t.setBodyText(body);
        t.setButtonsConfig(buttons);
        return t;
    }

    @Test
    void whatsAppBodySlotOfALearnerLinkGetsTheCode() {
        when(repo.findByInstituteIdAndNameAndLanguage(eq(INSTITUTE), eq("reminder"), any()))
                .thenReturn(Optional.of(template("Hi {{1}}, join: https://me.example.org/study-library/live-class/{{2}}", null)));
        FakeStamper stamper = new FakeStamper(repo, "*");
        Map<String, String> vars = new HashMap<>(Map.of("1", "Asha", "2", "asha"));
        List<Map<String, Map<String, String>>> body = List.of(Map.of("919800000001", vars));

        LoginLinkStamper.WhatsAppParams out = stamper.stampWhatsApp(INSTITUTE, "reminder", "en", body, null);

        Map<String, String> sent = out.bodyParams().get(0).get("919800000001");
        assertEquals("Asha", sent.get("1"));
        assertEquals("asha?lc=CODE-asha", sent.get("2"));
        assertEquals("asha", vars.get("2"), "the caller's map is not changed");
    }

    @Test
    void whatsAppButtonSuffixGetsTheCode() {
        when(repo.findByInstituteIdAndNameAndLanguage(eq(INSTITUTE), eq("access"), any()))
                .thenReturn(Optional.of(template("Your access is ready.",
                        "[{\"type\":\"URL\",\"text\":\"Open\",\"url\":\"https://learner.example.com/go/{{1}}\"}]")));
        FakeStamper stamper = new FakeStamper(repo, "*");
        List<Map<String, Map<String, String>>> body = List.of(Map.of("919800000001",
                new HashMap<>(Map.of("_buttonUrl", "asha"))));

        LoginLinkStamper.WhatsAppParams out = stamper.stampWhatsApp(INSTITUTE, "access", "en", body,
                Map.of("919800000001", "asha"));

        assertEquals("asha?lc=CODE-asha", out.buttonUrlParams().get("919800000001"));
        assertEquals("asha?lc=CODE-asha", out.bodyParams().get(0).get("919800000001").get("_buttonUrl"));
    }

    @Test
    void aSlotAlsoShownAsTextIsNotStamped() {
        assertEquals(Set.of(), LoginLinkStamper.slots("Hi {{2}}, join https://x.org/go/{{2}}"));
        assertEquals(Set.of("2"), LoginLinkStamper.slots("Hi {{1}}, join https://x.org/go/{{2}}"));
    }

    @Test
    void templatesWithoutLearnerLinksAreUntouched() {
        when(repo.findByInstituteIdAndNameAndLanguage(eq(INSTITUTE), eq("plain"), any()))
                .thenReturn(Optional.of(template("Hello {{1}}", null)));
        FakeStamper stamper = new FakeStamper(repo, "*");
        List<Map<String, Map<String, String>>> body = List.of(Map.of("9198", Map.of("1", "asha")));
        LoginLinkStamper.WhatsAppParams out = stamper.stampWhatsApp(INSTITUTE, "plain", "en", body, null);
        assertSame(body, out.bodyParams());
        assertEquals(List.of(), stamper.asked);
    }

    @Test
    void linksWithoutASchemeGetTheCodeToo() {
        FakeStamper stamper = new FakeStamper(repo, "*");
        assertEquals("<a href=\"me.example.org/study-library/live-class/asha?lc=CODE-asha\">Join</a>",
                stamper.stampText(INSTITUTE, "<a href=\"me.example.org/study-library/live-class/asha\">Join</a>", "email"));
        assertEquals("Join: learn.example.co.in/go/ravi.k@x.com?lc=CODE-ravi.k_x.com.",
                stamper.stampText(INSTITUTE, "Join: learn.example.co.in/go/ravi.k@x.com.", "email"));
    }

    @Test
    void textThatOnlyLooksLikeALinkIsLeftAlone() {
        FakeStamper stamper = new FakeStamper(repo, "*");
        for (String text : List.of("notes/go/asha", "a@me.example.org/go/asha", "/study-library/live-class/asha",
                "me.example.org/go/asha/more", "custom://me.example.org/go/asha")) {
            assertEquals(text, stamper.stampText(INSTITUTE, text, "email"));
        }
        assertEquals(List.of(), stamper.asked);
    }

    @Test
    void aLongBodyWithoutLinksIsQuick() {
        FakeStamper stamper = new FakeStamper(repo, "*");
        String body = "<img src=\"data:image/png;base64," + "iVBORw0KGgo/AAAAN+a.b.c-d".repeat(80_000) + "\">"
                + "<a href=\"me.example.org/go/asha\">x</a>";
        String out = org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(java.time.Duration.ofSeconds(5),
                () -> stamper.stampText(INSTITUTE, body, "email"));
        assertEquals(body.length() + "?lc=CODE-asha".length(), out.length());
    }

    @Test
    void whatsAppParameterHoldingTheWholeLinkGetsTheCode() {
        FakeStamper stamper = new FakeStamper(repo, "*"); // template not known here
        List<Map<String, Map<String, String>>> body = List.of(Map.of("919800000001", new HashMap<>(Map.of(
                "1", "asha", "6", "https://me.example.org/study-library/live-class/asha"))));

        LoginLinkStamper.WhatsAppParams out = stamper.stampWhatsApp(INSTITUTE, "daily", "en", body, null);

        Map<String, String> sent = out.bodyParams().get(0).get("919800000001");
        assertEquals("asha", sent.get("1"), "a name is not a link");
        assertEquals("https://me.example.org/study-library/live-class/asha?lc=CODE-asha", sent.get("6"));
    }

    @Test
    void buttonSuffixThatBringsTheRouteGetsTheCode() {
        FakeStamper stamper = new FakeStamper(repo, "*");
        List<Map<String, Map<String, String>>> body = List.of(Map.of("919800000001", new HashMap<>(Map.of("1", "Asha"))));
        LoginLinkStamper.WhatsAppParams out = stamper.stampWhatsApp(INSTITUTE, "daily", "en", body,
                Map.of("919800000001", "study-library/live-class/asha"));
        assertEquals("study-library/live-class/asha?lc=CODE-asha", out.buttonUrlParams().get("919800000001"));
    }

    @Test
    void aTemplateStoredWithoutALanguageIsFound() {
        when(repo.findByInstituteIdAndName(INSTITUTE, "synced"))
                .thenReturn(List.of(template("Join https://me.example.org/go/{{2}}", null)));
        FakeStamper stamper = new FakeStamper(repo, "*");
        List<Map<String, Map<String, String>>> body = List.of(Map.of("919800000001", new HashMap<>(Map.of("2", "asha"))));
        LoginLinkStamper.WhatsAppParams out = stamper.stampWhatsApp(INSTITUTE, "synced", "en", body, null);
        assertEquals("asha?lc=CODE-asha", out.bodyParams().get(0).get("919800000001").get("2"));
    }

    /** The button of the class reminder mails, as sent: no scheme, whatever the portal's host. */
    @Test
    void classReminderButtonsGetTheCodeOnAnyHost() {
        FakeStamper stamper = new FakeStamper(repo, "*");
        for (String host : List.of("learner-x.vacademy.io", "x-school.vacademy.io", "students.example.com",
                "lms.example.com", "learn.example.co.uk", "*.example.in")) {
            for (String user : List.of("asha", "ravi.k@x.com")) {
                String open = "<a href=\"" + host + "/study-library/live-class/" + user;
                String rest = "\" target=\"_blank\" style=\"display:inline-block\">Join the Live Class</a>";
                assertEquals(open + "?lc=CODE-" + user.replace("@", "_") + rest,
                        stamper.stampText(INSTITUTE, open + rest, "email"));
            }
        }
    }

    @Test
    void anEscapedQueryStaysEscaped() {
        FakeStamper stamper = new FakeStamper(repo, "*");
        assertEquals("<a href=\"https://me.example.org/go/asha?a=1&amp;b=2&amp;lc=CODE-asha\">x</a>",
                stamper.stampText(INSTITUTE, "<a href=\"https://me.example.org/go/asha?a=1&amp;b=2\">x</a>", "email"));
        String coded = "<a href=\"me.example.org/go/asha?a=1&amp;lc=OLD\">x</a>";
        assertEquals(coded, stamper.stampText(INSTITUTE, coded, "email"));
    }

    @Test
    void assetsMailAddressesAndOtherPagesAreLeftAlone() {
        FakeStamper stamper = new FakeStamper(repo, "*");
        String html = "<img src=\"cdn.example.com/study-library/live-class/asha/logo.png\"> asha@example.com "
                + "<a href=\"mailto:asha@example.com\">m</a> <a href=\"me.example.org/register/live-class?sessionId=1\">r</a> "
                + "me.example.org/study-library/live-class me.example.org/courses/asha";
        assertEquals(html, stamper.stampText(INSTITUTE, html, "email"));
        assertEquals(List.of(), stamper.asked);
    }

    @Test
    void aChatbotPutsACodeOnlyOnTheContactsOwnLink() {
        when(repo.findByInstituteIdAndNameAndLanguage(eq(INSTITUTE), eq("access"), any())).thenReturn(Optional.of(
                template("Hi {{1}}, https://x.org/go/{{2}}", "[{\"url\":\"https://x.org/go/{{1}}\"}]")));
        FakeStamper stamper = new FakeStamper(repo, "*");
        Map<String, Object> asha = Map.of("user", Map.of("username", "Asha"));

        assertEquals(List.of("asha", "asha?lc=CODE-asha"),
                stamper.stampOwnLinks(INSTITUTE, "access", "en", List.of("asha", "asha"), asha));
        assertEquals("asha?lc=CODE-asha", stamper.stampOwnButton(INSTITUTE, "access", "en", "asha", asha));
        assertEquals(List.of("x", "asha?lc=CODE-asha"), stamper.stampOwnLinks(INSTITUTE, "access", "en",
                List.of("x", "asha"), Map.of("username", "asha")));

        stamper.asked.clear();
        List<String> typed = List.of("x", "ravi.k@x.com");
        assertEquals(typed, stamper.stampOwnLinks(INSTITUTE, "access", "en", typed, asha));
        assertEquals(List.of("https://x.org/go/ravi.k@x.com"), stamper.stampOwnLinks(INSTITUTE, "other", "en",
                List.of("https://x.org/go/ravi.k@x.com"), asha));
        assertEquals(typed, stamper.stampOwnLinks(INSTITUTE, "access", "en", typed, null));
        assertEquals("ravi.k@x.com", stamper.stampOwnButton(INSTITUTE, "access", "en", "ravi.k@x.com", asha));
        assertEquals(List.of(), stamper.asked, "no code is even made for anyone else");
    }
}
