package vacademy.io.admin_core_service.features.applications.messages;

import org.junit.jupiter.api.Test;
import vacademy.io.common.exceptions.InvalidRequestException;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MessageTextsTest {

    private static final String BODY = "Hello {{name}}, apply for {{course}} here: {{ link }}\nThank you, {{name}}.";

    @Test
    void blanksAreNumberedInTheOrderTheyAppearAndKeepTheirNumber() {
        assertThat(MessageTexts.blanks(BODY)).containsExactly("name", "course", "link");
        assertThat(MessageTexts.numbered(BODY)).isEqualTo("Hello {{1}}, apply for {{2}} here: {{3}}\nThank you, {{1}}.");
    }

    @Test
    void whatPeopleTypedCannotBreakTheEmail() {
        Map<String, String> values = Map.of("name", "<b>A$1</b>", "course", "B & C", "link", "https://x.example/apply/a?b=1&c=2");
        assertThat(MessageTexts.html(BODY, values)).isEqualTo("<p>Hello &lt;b&gt;A$1&lt;/b&gt;, apply for B &amp; C here: "
                + "<a href=\"https://x.example/apply/a?b=1&amp;c=2\">https://x.example/apply/a?b=1&amp;c=2</a><br>Thank you, &lt;b&gt;A$1&lt;/b&gt;.</p>");
    }

    @Test
    void whatCannotBeSentIsRefusedWhenSaving() {
        assertThatCode(() -> MessageTexts.check(Moment.INVITE, "Apply", BODY, true)).doesNotThrowAnyException();
        refused(Moment.INVITE, "Hello {{name}}, please apply.", true, "{{link}}");
        refused(Moment.STEP, "Hello {{child}}, hi.", true, "{{child}}");
        refused(Moment.STEP, "{{name}}, please pay.", true, "WhatsApp needs some words");
        refused(Moment.STEP, "Pay at {{link}}", true, "WhatsApp needs some words");
        refused(Moment.STEP, "Pay {{course}} {{link}} now", true, "WhatsApp needs some words");
        refused(Moment.STEP, "x".repeat(901), false, "900");
        assertThatCode(() -> MessageTexts.check(Moment.STEP, "Pay", "Pay at {{link}}", false)).doesNotThrowAnyException();
    }

    private static void refused(Moment moment, String body, boolean whatsapp, String why) {
        assertThatThrownBy(() -> MessageTexts.check(moment, "S", body, whatsapp)).isInstanceOf(InvalidRequestException.class).hasMessageContaining(why);
    }

    @Test
    void changedWordsNeedANewApprovalAndTheSameWordsDoNot() {
        String name = MessageTexts.templateName("en", "MARKETING", BODY);
        assertThat(name).matches("[a-z0-9_]{1,100}").isEqualTo(MessageTexts.templateName("en", "MARKETING", BODY + " "));
        assertThat(name).isNotEqualTo(MessageTexts.templateName("en", "MARKETING", BODY + "!"))
                .isNotEqualTo(MessageTexts.templateName("hi", "MARKETING", BODY));
    }
}
