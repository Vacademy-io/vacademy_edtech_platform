package vacademy.io.admin_core_service.features.workflow.engine;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SendEmailNodeSenderTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void standardTypesAreUpperCasedAndNamedSendersAreKeptAsTyped() {
        assertThat(SendEmailNodeHandler.normaliseEmailType(" promotional_email ")).isEqualTo("PROMOTIONAL_EMAIL");
        assertThat(SendEmailNodeHandler.normaliseEmailType("Teacher Email")).isEqualTo("Teacher Email");
    }

    @Test
    void copyRecipientsComeFromAListOrACommaSeparatedString() throws Exception {
        assertThat(SendEmailNodeHandler.readCopyRecipients(mapper.readTree("[\"a@x.com\",\"nope\",\"a@x.com\"]")))
                .containsExactly("a@x.com");
        assertThat(SendEmailNodeHandler.readCopyRecipients(mapper.readTree("\"a@x.com, b@x.com\"")))
                .containsExactly("a@x.com", "b@x.com");
        assertThat(SendEmailNodeHandler.readCopyRecipients(mapper.readTree("{}").path("cc"))).isEmpty();
    }
}
