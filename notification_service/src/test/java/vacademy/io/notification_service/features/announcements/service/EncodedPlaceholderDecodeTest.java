package vacademy.io.notification_service.features.announcements.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class EncodedPlaceholderDecodeTest {

    @Test
    void decodesPlaceholderThatTheEditorEncodedInsideALink() {
        String html = "<a href=\"https://learner.example.com/un/em/%7B%7Busername%7D%7D/MARKETING_EMAIL?instituteId=abc\">Unsubscribe</a>";

        assertThat(AnnouncementDeliveryService.decodeEncodedPlaceholders(html))
                .isEqualTo("<a href=\"https://learner.example.com/un/em/{{username}}/MARKETING_EMAIL?instituteId=abc\">Unsubscribe</a>");
    }

    @Test
    void decodesLowercaseHexAndSeveralPlaceholders() {
        String html = "?u=%7b%7busername%7d%7d&e=%7B%7Bemail%7D%7D";

        assertThat(AnnouncementDeliveryService.decodeEncodedPlaceholders(html))
                .isEqualTo("?u={{username}}&e={{email}}");
    }

    @Test
    void leavesOtherPercentEncodingAndPlainPlaceholdersAlone() {
        String html = "<p>Hi {{first_name}}</p><a href=\"https://x.com/?q=a%20b&amp;r=%7Bnot%7D\">x</a>";

        assertThat(AnnouncementDeliveryService.decodeEncodedPlaceholders(html)).isEqualTo(html);
    }

    @Test
    void foldsPasswordAliasesIntoThePasswordTag() {
        String html = "<p>{{user_password}} {{ password }} {{Your_Password}} {{password}}</p>";

        assertThat(AnnouncementDeliveryService.decodeEncodedPlaceholders(html))
                .isEqualTo("<p>{{password}} {{password}} {{password}} {{password}}</p>");
    }

    @Test
    void foldsAnEncodedPasswordAliasToo() {
        assertThat(AnnouncementDeliveryService.decodeEncodedPlaceholders("?p=%7B%7Buser_password%7D%7D"))
                .isEqualTo("?p={{password}}");
    }

    @Test
    void leavesResetPasswordLinkAlone() {
        String html = "<a href=\"{{reset_password_link}}\">Reset</a>";

        assertThat(AnnouncementDeliveryService.decodeEncodedPlaceholders(html)).isEqualTo(html);
    }

    @Test
    void handlesNull() {
        assertThat(AnnouncementDeliveryService.decodeEncodedPlaceholders(null)).isNull();
    }
}
