package vacademy.io.notification_service.features.credential_text;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;
import vacademy.io.notification_service.features.chatbot_flow.dto.InboxMessageDTO;
import vacademy.io.notification_service.features.chatbot_flow.dto.InboxSendRequest;
import vacademy.io.notification_service.features.chatbot_flow.engine.provider.ChatbotMessageProvider;
import vacademy.io.notification_service.features.chatbot_flow.repository.NotificationTemplateRepository;
import vacademy.io.notification_service.features.chatbot_flow.service.ChatbotEscalationService;
import vacademy.io.notification_service.features.chatbot_flow.service.WhatsAppInboxService;
import vacademy.io.notification_service.features.chatbot_flow.service.WhatsAppMediaPolicy;
import vacademy.io.notification_service.features.chatbot_flow.service.WhatsAppSendFailureService;
import vacademy.io.notification_service.features.chatbot_flow.service.WhatsAppTemplateRenderer;
import vacademy.io.notification_service.features.combot.entity.ChannelToInstituteMapping;
import vacademy.io.notification_service.features.combot.repository.ChannelToInstituteMappingRepository;
import vacademy.io.notification_service.features.notification_log.entity.NotificationLog;
import vacademy.io.notification_service.features.notification_log.repository.NotificationLogRepository;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * What the message history keeps of a WhatsApp message written by hand: a reply from the inbox, a
 * caption, a reply sent for the engagement engine, a row for a send that was refused. The message
 * that goes out is the one that was written.
 */
class CredentialWhatsAppTypedTextTest {

    private static final String INSTITUTE = "inst-1";
    private static final String PHONE = "919876543210";
    private static final String IMAGE_URL = "https://203.0.113.10/uploads/report.png";
    private static final String MARK = CredentialWhatsAppText.MARK;

    /** Made-up texts. The first block gives the same result as the statements run on the stored rows. */
    static Stream<Arguments> texts() {
        return Stream.of(
                arguments("Hello\nUsername: abc\nPassword: Xy@12345\nThanks",
                        "Hello\nUsername: abc\nPassword: " + MARK + "\nThanks"),
                arguments("Password - plainword", "Password - " + MARK),
                arguments("Login id: a1\nPassword: Qw#9999x\nSecond Password: Zz@1111y",
                        "Login id: a1\nPassword: " + MARK + "\nSecond Password: " + MARK),
                arguments("Password: " + MARK, "Password: " + MARK),
                arguments("Reset password: https://example.com/reset", "Reset password: https://example.com/reset"),
                arguments("PASSWORD = Late@9999", "PASSWORD = " + MARK),
                arguments("Please reset your password today", "Please reset your password today"),
                arguments("User: p1 Pwd: Tt@33333\n\u092c\u093e\u0926 \u092e\u0947\u0902",
                        "User: p1 Pwd: " + MARK + "\n\u092c\u093e\u0926 \u092e\u0947\u0902"),
                arguments("Password:\n\nRegards, Office", "Password:\n\nRegards, Office"),
                arguments("Your password reset - done today", "Your password reset - done today"),
                arguments("ID: 77 *Password:* *Star@2222*", "ID: 77 *Password:* *" + MARK),
                arguments("password: www.example.com/login", "password: www.example.com/login"),
                arguments("Password = Eq@44444 and Password : Sp@55555",
                        "Password = " + MARK + " and Password : " + MARK),
                arguments("Password:\nNext@7777\nThanks", "Password:\n" + MARK + "\nThanks"),
                arguments("*Password:*\n  *Bold@8888*", "*Password:*\n  *" + MARK),
                arguments("Password:\nplease use the one I sent", "Password:\nplease use the one I sent"),
                arguments("passwd=abc123", "passwd=" + MARK),
                arguments("Pass word: Two@Words1", "Pass word: " + MARK),
                arguments("Password:\u00a0Nb@99999", "Password:\u00a0" + MARK),
                arguments("password:Tight@1 ok", "password:" + MARK + " ok"),
                arguments("Password:\nhttps://example.com/set", "Password:\nhttps://example.com/set"),
                arguments("my pwd - Dash@5555.", "my pwd - " + MARK),
                arguments("password: a/b", "password: " + MARK),
                arguments("", ""),

                // After "is" the value has to look like a password. A value after a space alone is not read.
                arguments("The password is Tell@1234", "The password is " + MARK),
                arguments("Your password is: Colon@12", "Your password is: " + MARK),
                arguments("password for ravi is Ab12cd, change it later", "password for ravi is " + MARK + " change it later"),
                arguments("Your password is *Bold@99*", "Your password is *" + MARK),
                arguments("Your username is ravi and password is Ravi@2024",
                        "Your username is ravi and password is " + MARK),
                arguments("new password Abc@1234 from today", "new password Abc@1234 from today"),
                arguments("Password 123456", "Password 123456"),
                arguments("your password is wrong", "your password is wrong"),
                arguments("The password is not working", "The password is not working"),
                arguments("your password is case-sensitive", "your password is case-sensitive"),
                arguments("Password is abc", "Password is abc"),
                arguments("password is 12 characters long", "password is 12 characters long"),
                arguments("password is https://example.com/reset1", "password is https://example.com/reset1"),
                arguments("password issue#12 is open", "password issue#12 is open"),
                arguments("Password 2FA is enabled", "Password 2FA is enabled"),
                arguments("this file is password protected", "this file is password protected"),
                arguments("Password123 is the old one", "Password123 is the old one"),
                arguments("Fee receipt no: 4411 is attached", "Fee receipt no: 4411 is attached"));
    }

    @ParameterizedTest
    @MethodSource("texts")
    @DisplayName("a password after its label is not kept; everything else stays as written")
    void marksThePasswordOnly(String typed, String kept) {
        assertThat(CredentialWhatsAppText.markTyped(typed)).isEqualTo(kept);
    }

    @ParameterizedTest
    @MethodSource("texts")
    @DisplayName("a kept text does not change when it is read again")
    void keptTextStaysTheSame(String typed, String kept) {
        assertThat(CredentialWhatsAppText.markTyped(kept)).isEqualTo(kept);
    }

    @Test
    @DisplayName("with keep the text is the one that was written")
    void keepLeavesTheText() {
        assertThat(CredentialWhatsAppText.keeping().typedWithoutPasswords("Password: Xy@12345"))
                .isEqualTo("Password: Xy@12345");
        assertThat(dropping().typedWithoutPasswords("Password: Xy@12345")).isEqualTo("Password: " + MARK);
        assertThat(dropping().typedWithoutPasswords(null)).isNull();
    }

    // ==================== The stores ====================

    private NotificationLogRepository logRepository;
    private ChatbotMessageProvider provider;
    private WhatsAppSendFailureService failureService;
    private WhatsAppInboxService inbox;

    private static CredentialWhatsAppText dropping() {
        return new CredentialWhatsAppText("drop", mock(NotificationTemplateRepository.class));
    }

    @BeforeEach
    void setUp() {
        logRepository = mock(NotificationLogRepository.class);
        ChannelToInstituteMappingRepository channelRepository = mock(ChannelToInstituteMappingRepository.class);
        WhatsAppTemplateRenderer renderer = mock(WhatsAppTemplateRenderer.class);
        provider = mock(ChatbotMessageProvider.class);
        WhatsAppMediaPolicy mediaPolicy = spy(new WhatsAppMediaPolicy());
        doNothing().when(mediaPolicy).checkSize(any());
        when(provider.supports(anyString())).thenReturn(true);
        when(renderer.newCache()).thenReturn(new HashMap<>());
        ChannelToInstituteMapping mapping = new ChannelToInstituteMapping();
        mapping.setChannelId("channel-1");
        mapping.setChannelType("WHATSAPP_WATI");
        when(channelRepository.findAllByInstituteId(INSTITUTE)).thenReturn(List.of(mapping));
        when(logRepository.save(any(NotificationLog.class))).thenAnswer(invocation -> invocation.getArgument(0));
        NotificationLog inbound = new NotificationLog();
        inbound.setNotificationDate(Instant.now().minusSeconds(600));
        when(logRepository.findTopByChannelIdAndInstituteIdAndNotificationTypeOrderByNotificationDateDesc(
                PHONE, INSTITUTE, "WHATSAPP_MESSAGE_INCOMING")).thenReturn(Optional.of(inbound));

        failureService = new WhatsAppSendFailureService(logRepository, new ObjectMapper());
        ReflectionTestUtils.setField(failureService, "credentialWhatsAppText", dropping());
        inbox = new WhatsAppInboxService(logRepository, channelRepository, renderer,
                mock(ChatbotEscalationService.class), failureService, mediaPolicy, new ObjectMapper(),
                List.of(provider));
        inbox.setCredentialWhatsAppText(dropping());
    }

    private NotificationLog savedRow() {
        ArgumentCaptor<NotificationLog> row = ArgumentCaptor.forClass(NotificationLog.class);
        verify(logRepository, atLeastOnce()).save(row.capture());
        return row.getValue();
    }

    @Test
    @DisplayName("a typed reply goes out as written and is kept without its password")
    void typedReply() {
        when(provider.sendText(anyString(), anyString(), anyString(), anyString())).thenReturn("wamid-1");

        InboxMessageDTO shown = inbox.sendReply(PHONE, "Login: ravi01\nPassword: Xy@12345", INSTITUTE);

        verify(provider).sendText(PHONE, "Login: ravi01\nPassword: Xy@12345", INSTITUTE, "channel-1");
        assertThat(savedRow().getBody()).isEqualTo("Login: ravi01\nPassword: " + MARK);
        assertThat(shown.getBody()).isEqualTo("Login: ravi01\nPassword: " + MARK);
    }

    @Test
    @DisplayName("a reply without a password is kept as written")
    void plainReply() {
        when(provider.sendText(anyString(), anyString(), anyString(), anyString())).thenReturn("wamid-2");

        InboxMessageDTO shown = inbox.sendReply(PHONE, "Your class starts at 5 pm", INSTITUTE);

        assertThat(savedRow().getBody()).isEqualTo("Your class starts at 5 pm");
        assertThat(shown.getBody()).isEqualTo("Your class starts at 5 pm");
    }

    @Test
    @DisplayName("a reply the provider refused is kept without its password")
    void refusedReply() {
        when(provider.sendText(anyString(), anyString(), anyString(), anyString()))
                .thenThrow(new IllegalStateException("outside the window"));

        assertThatThrownBy(() -> inbox.sendReply(PHONE, "pwd = Late@9999", INSTITUTE))
                .isInstanceOf(ResponseStatusException.class);

        assertThat(savedRow().getBody()).isEqualTo("pwd = " + MARK);
    }

    @Test
    @DisplayName("a caption is kept without its password, on the row and in its details")
    void caption() throws Exception {
        when(provider.sendMedia(anyString(), anyString(), anyString(), any(), any(), anyString(), anyString()))
                .thenReturn("wamid-3");

        inbox.sendMediaReply(InboxSendRequest.builder().phone(PHONE).instituteId(INSTITUTE)
                .text("Admit card. Password: Card@2026").mediaType("image").mediaUrl(IMAGE_URL).build());

        verify(provider).sendMedia(eq(PHONE), eq("image"), eq(IMAGE_URL), eq("Admit card. Password: Card@2026"),
                any(), eq(INSTITUTE), eq("channel-1"));
        NotificationLog row = savedRow();
        assertThat(row.getBody()).isEqualTo("Admit card. Password: " + MARK);
        JsonNode details = new ObjectMapper().readTree(row.getMessagePayload());
        assertThat(details.path("caption").asText()).isEqualTo("Admit card. Password: " + MARK);
        assertThat(row.getMessagePayload()).doesNotContain("Card@2026");
    }

    @Test
    @DisplayName("a reply sent for the engagement engine is kept without its password")
    void engagementReply() {
        when(provider.sendText(anyString(), anyString(), anyString(), anyString())).thenReturn("wamid-4");

        inbox.sendEngagementReply(PHONE, "Your password is Tell@1234", INSTITUTE, "action-1");

        verify(provider).sendText(PHONE, "Your password is Tell@1234", INSTITUTE, "channel-1");
        assertThat(savedRow().getBody()).isEqualTo("Your password is " + MARK);
    }

    @Test
    @DisplayName("without the switch a typed reply is kept as written")
    void keepMode() {
        inbox.setCredentialWhatsAppText(CredentialWhatsAppText.keeping());
        when(provider.sendText(anyString(), anyString(), anyString(), anyString())).thenReturn("wamid-5");

        inbox.sendReply(PHONE, "Password: Xy@12345", INSTITUTE);

        assertThat(savedRow().getBody()).isEqualTo("Password: Xy@12345");
    }
}
