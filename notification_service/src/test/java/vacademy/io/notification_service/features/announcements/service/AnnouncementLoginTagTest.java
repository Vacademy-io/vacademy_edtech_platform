package vacademy.io.notification_service.features.announcements.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.common.auth.dto.UserCredentials;
import vacademy.io.common.auth.entity.User;
import vacademy.io.notification_service.features.announcements.client.AuthServiceClient;
import vacademy.io.notification_service.features.announcements.controller.AnnouncementInternalController;
import vacademy.io.notification_service.features.announcements.dto.CreateAnnouncementRequest;
import vacademy.io.notification_service.features.announcements.entity.Announcement;
import vacademy.io.notification_service.features.announcements.entity.AnnouncementMedium;
import vacademy.io.notification_service.features.announcements.entity.RecipientMessage;
import vacademy.io.notification_service.features.announcements.entity.RichTextData;
import vacademy.io.notification_service.features.announcements.enums.MediumType;
import vacademy.io.notification_service.features.announcements.enums.MessageStatus;
import vacademy.io.notification_service.features.announcements.repository.AnnouncementMediumRepository;
import vacademy.io.notification_service.features.announcements.repository.AnnouncementRepository;
import vacademy.io.notification_service.features.announcements.repository.RecipientMessageRepository;
import vacademy.io.notification_service.features.announcements.repository.RichTextDataRepository;
import vacademy.io.notification_service.features.announcements.security.InternalClientGuard;
import vacademy.io.notification_service.features.notification_log.entity.NotificationLog;
import vacademy.io.notification_service.features.notification_log.repository.NotificationLogRepository;
import vacademy.io.notification_service.features.send.dto.UnifiedSendRequest;
import vacademy.io.notification_service.features.send.dto.UnifiedSendResponse;
import vacademy.io.notification_service.features.send.service.UnifiedSendService;

import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * An announcement e-mail whose text has the login-password tag: a recipient gets it at their own
 * address, and only if the person who created the announcement may see that recipient's login.
 */
class AnnouncementLoginTagTest {

    private static final String OF_THE_INSTITUTE = "learner-1";
    private static final String NOT_THE_SENDERS = "person-2";

    private final AnnouncementRepository announcements = mock(AnnouncementRepository.class);
    private final RichTextDataRepository texts = mock(RichTextDataRepository.class);
    private final AnnouncementMediumRepository mediums = mock(AnnouncementMediumRepository.class);
    private final RecipientMessageRepository messages = mock(RecipientMessageRepository.class);
    private final NotificationLogRepository history = mock(NotificationLogRepository.class);
    private final AuthServiceClient auth = mock(AuthServiceClient.class);
    private final UnifiedSendService sender = mock(UnifiedSendService.class);

    private final Announcement announcement = new Announcement();
    private final RichTextData text = new RichTextData();
    private final AnnouncementMedium medium = new AnnouncementMedium();
    private final List<RecipientMessage> recipients = new ArrayList<>();

    private final Logger serviceLog = (Logger) LoggerFactory.getLogger(AnnouncementDeliveryService.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private AnnouncementDeliveryService delivery;

    @BeforeEach
    void setUp() throws Exception {
        announcement.setId("ann-1");
        announcement.setTitle("Welcome");
        announcement.setInstituteId("inst-1");
        announcement.setCreatedBy("sender-1");
        announcement.setRichTextId("text-1");
        text.setContent("<p>{{username}} / {{password}}</p>");
        medium.setMediumType(MediumType.EMAIL);
        medium.setMediumConfig(Map.of("subject", "Welcome"));
        when(announcements.findById("ann-1")).thenReturn(Optional.of(announcement));
        when(texts.findById("text-1")).thenReturn(Optional.of(text));
        when(mediums.findByAnnouncementIdAndIsActive("ann-1", true)).thenReturn(List.of(medium));
        when(messages.findByAnnouncementIdAndStatusAndMediumTypeAndIdGreaterThanOrderByIdAsc(
                eq("ann-1"), eq(MessageStatus.PENDING), eq(MediumType.EMAIL), eq(""), any()))
                .thenAnswer(call -> new ArrayList<>(recipients));
        when(auth.getUsersByIdsInBatches(anyList(), anyInt())).thenAnswer(call -> ((List<String>) call.getArgument(0))
                .stream().map(AnnouncementLoginTagTest::person).toList());
        when(auth.getUsersByIds(anyList())).thenAnswer(call -> ((List<String>) call.getArgument(0))
                .stream().map(AnnouncementLoginTagTest::person).toList());
        when(sender.routeSync(any())).thenReturn(UnifiedSendResponse.builder().accepted(1).total(1)
                .results(List.of(UnifiedSendResponse.RecipientResult.builder().success(true).build())).build());

        Constructor<?> constructor = Arrays.stream(AnnouncementDeliveryService.class.getDeclaredConstructors())
                .max(Comparator.comparingInt(Constructor::getParameterCount)).orElseThrow();
        Object[] real = {announcements, texts, mediums, messages, history, auth, sender};
        delivery = (AnnouncementDeliveryService) constructor.newInstance(Arrays.stream(constructor.getParameterTypes())
                .map(type -> Arrays.stream(real).filter(type::isInstance).findFirst().orElseGet(() -> mock(type)))
                .toArray());
        ReflectionTestUtils.setField(delivery, "userBatchSize", 100);
        ReflectionTestUtils.setField(delivery, "deliveryBatchSize", 500);
        ReflectionTestUtils.setField(delivery, "emailRateLimit", 1000d);

        logs.start();
        // The level is this class's own: a Spring context started earlier in the same run may have set another one.
        serviceLog.setLevel(Level.INFO);
        serviceLog.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        serviceLog.detachAppender(logs);
        serviceLog.setLevel(null);
    }

    private static User person(String id) {
        User user = new User();
        user.setId(id);
        user.setUsername(id + "-name");
        user.setEmail(id + "@example.com");
        return user;
    }

    private static UserCredentials login(String id, String password) {
        return new UserCredentials(id + "-name", password, id, null);
    }

    private RecipientMessage recipient(String userId) {
        RecipientMessage message = new RecipientMessage();
        message.setId("msg-" + userId);
        message.setAnnouncementId("ann-1");
        message.setUserId(userId);
        recipients.add(message);
        return message;
    }

    /** What auth-service answers for this sender: only the people whose login the sender may see. */
    private void senderMaySee(UserCredentials... logins) {
        when(auth.getUsersCredentialsForViewer(anyList(), eq("sender-1"))).thenReturn(List.of(logins));
    }

    private void mode(String mode) {
        ReflectionTestUtils.setField(delivery, "loginTagMode", mode);
    }

    /** The mails that went out, as "address: text". */
    private List<String> mails() {
        ArgumentCaptor<UnifiedSendRequest> sent = ArgumentCaptor.forClass(UnifiedSendRequest.class);
        verify(sender, atLeast(0)).routeSync(sent.capture());
        return sent.getAllValues().stream()
                .map(mail -> mail.getRecipients().get(0).getEmail() + ": " + mail.getOptions().getEmailBody()).toList();
    }

    private List<String> markerLines() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage)
                .filter(line -> line.startsWith("ANNOUNCEMENT_LOGIN_")).toList();
    }

    @Test
    void aRecipientWhoseLoginTheSenderMaySeeGetsItAtTheirOwnAddress() {
        RecipientMessage learner = recipient(OF_THE_INSTITUTE);
        senderMaySee(login(OF_THE_INSTITUTE, "stored-1"));

        delivery.deliverAnnouncement("ann-1");

        assertThat(mails()).containsExactly("learner-1@example.com: <p>learner-1-name / stored-1</p>");
        assertThat(learner.getStatus()).isEqualTo(MessageStatus.DELIVERED);
        verify(auth).getUsersCredentialsForViewer(List.of(OF_THE_INSTITUTE), "sender-1");
        verify(auth, never()).getUsersCredentials(any());
        assertThat(markerLines()).isEmpty();
    }

    @Test
    void anEditSavedWhileTheTextIsReadIsDeliveredInItsEditorsName() {
        recipient(OF_THE_INSTITUTE);
        Announcement edited = new Announcement();
        edited.setId("ann-1");
        edited.setInstituteId("I1");
        edited.setRichTextId("text-1");
        edited.setCreatedBy("editor-2");
        RichTextData text = texts.findById("text-1").orElseThrow();
        when(texts.findById("text-1")).thenAnswer(call -> {
            when(announcements.findById("ann-1")).thenReturn(Optional.of(edited));
            return Optional.of(text);
        });
        senderMaySee(login(OF_THE_INSTITUTE, "stored-1"));

        delivery.deliverAnnouncement("ann-1");

        verify(auth).getUsersCredentialsForViewer(List.of(OF_THE_INSTITUTE), "editor-2");
        assertThat(mails()).isEmpty();
    }

    @Test
    void anAnnouncementMadeByAServiceCarriesNoLogin() {
        AnnouncementService service = mock(AnnouncementService.class);
        AnnouncementInternalController route = new AnnouncementInternalController();
        ReflectionTestUtils.setField(route, "announcementService", service);
        ReflectionTestUtils.setField(route, "internalClientGuard", mock(InternalClientGuard.class));

        route.createAnnouncements("a-service", "signature", List.of(
                request("<p>{{username}} / {{password}} / {{ Your_Password }}</p>"),
                request("<a href=\"https://learn.example.com/?p=%7B%7Buser_password%7D%7D\">Open</a>"),
                request("<p>100%25 of {{name}} is done</p>")));

        ArgumentCaptor<CreateAnnouncementRequest> made = ArgumentCaptor.forClass(CreateAnnouncementRequest.class);
        verify(service, times(3)).createAnnouncement(made.capture());
        assertThat(made.getAllValues()).extracting(request -> request.getContent().getContent()).containsExactly(
                "<p>{{username}} / ******** / ********</p>",
                "<a href=\"https://learn.example.com/?p=********\">Open</a>",
                "<p>100%25 of {{name}} is done</p>");
    }

    private static CreateAnnouncementRequest request(String text) {
        CreateAnnouncementRequest request = new CreateAnnouncementRequest();
        request.setContent(new CreateAnnouncementRequest.RichTextDataRequest("html", text));
        return request;
    }

    @Test
    void theOthersGetNoMailAndTheReasonIsKept() {
        RecipientMessage other = recipient(NOT_THE_SENDERS);
        RecipientMessage learner = recipient(OF_THE_INSTITUTE);
        senderMaySee(login(OF_THE_INSTITUTE, "stored-1"));

        delivery.deliverAnnouncement("ann-1");

        assertThat(mails()).containsExactly("learner-1@example.com: <p>learner-1-name / stored-1</p>");
        assertThat(learner.getStatus()).isEqualTo(MessageStatus.DELIVERED);
        assertThat(other.getStatus()).isEqualTo(MessageStatus.FAILED);
        assertThat(other.getErrorMessage()).isEqualTo("Not sent: the sender may not see this person's login details");
        ArgumentCaptor<NotificationLog> rows = ArgumentCaptor.forClass(NotificationLog.class);
        verify(history, atLeast(2)).save(rows.capture());
        assertThat(rows.getAllValues()).filteredOn(row -> NOT_THE_SENDERS.equals(row.getUserId())).singleElement()
                .satisfies(row -> {
                    assertThat(row.getDeliveryStatus()).isEqualTo("FAILED");
                    assertThat(row.getDeliveryErrorMessage()).isEqualTo(other.getErrorMessage());
                    assertThat(row.getBody()).isEqualTo("Welcome");
                });
        assertThat(markerLines()).containsExactly("ANNOUNCEMENT_LOGIN_WITHHELD announcement=ann-1 institute=inst-1 "
                + "creator=sender-1 people=1 of=2 mode=enforce");
    }

    @ParameterizedTest
    @ValueSource(strings = {"{{password}}", "{{ Password }}", "{{user_password}}", "{{your_password}}", "%7B%7Bpassword%7D%7D"})
    void everySpellingOfTheTagFollowsTheRule(String tag) {
        text.setContent("<p>" + tag + "</p>");
        recipient(NOT_THE_SENDERS);
        recipient(OF_THE_INSTITUTE);
        senderMaySee(login(OF_THE_INSTITUTE, "stored-1"));

        delivery.deliverAnnouncement("ann-1");

        assertThat(mails()).containsExactly("learner-1@example.com: <p>stored-1</p>");
    }

    @Test
    void someoneWithoutAStoredPasswordStillGetsTheMail() {
        RecipientMessage learner = recipient(OF_THE_INSTITUTE);
        senderMaySee(login(OF_THE_INSTITUTE, null));

        delivery.deliverAnnouncement("ann-1");

        assertThat(mails()).containsExactly("learner-1@example.com: <p>learner-1-name / </p>");
        assertThat(learner.getStatus()).isEqualTo(MessageStatus.DELIVERED);
        assertThat(markerLines()).isEmpty();
    }

    @Test
    void whenTheLoginsCannotBeLookedUpNobodyIsSentAnEmptyOne() {
        RecipientMessage learner = recipient(OF_THE_INSTITUTE);
        when(auth.getUsersCredentialsForViewer(anyList(), anyString())).thenThrow(new IllegalStateException("no answer"));

        delivery.deliverAnnouncement("ann-1");

        assertThat(mails()).isEmpty();
        assertThat(learner.getStatus()).isEqualTo(MessageStatus.FAILED);
        assertThat(learner.getErrorMessage())
                .isEqualTo(AnnouncementDeliveryService.LOGINS_NOT_LOOKED_UP);
        assertThat(markerLines()).containsExactly(
                "ANNOUNCEMENT_LOGIN_LOOKUP_FAILED announcement=ann-1 people=1 mode=enforce error=IllegalStateException");
    }

    @Test
    void anAnnouncementWithoutTheTagLooksUpNoLogin() {
        text.setContent("<p>Hello {{username}}</p>");
        recipient(NOT_THE_SENDERS);

        delivery.deliverAnnouncement("ann-1");

        assertThat(mails()).containsExactly("person-2@example.com: <p>Hello person-2-name</p>");
        verify(auth, never()).getUsersCredentialsForViewer(any(), any());
        verify(auth, never()).getUsersCredentials(any());
    }

    @Test
    void inLogModeEveryoneIsSentTheMailAndTheLineIsWritten() {
        mode("log");
        RecipientMessage other = recipient(NOT_THE_SENDERS);
        recipient(OF_THE_INSTITUTE);
        senderMaySee(login(OF_THE_INSTITUTE, "stored-1"));
        when(auth.getUsersCredentials(anyList()))
                .thenReturn(List.of(login(NOT_THE_SENDERS, "stored-2"), login(OF_THE_INSTITUTE, "stored-1")));

        delivery.deliverAnnouncement("ann-1");

        assertThat(mails()).containsExactly("person-2@example.com: <p>person-2-name / stored-2</p>",
                "learner-1@example.com: <p>learner-1-name / stored-1</p>");
        assertThat(other.getStatus()).isEqualTo(MessageStatus.DELIVERED);
        assertThat(markerLines()).containsExactly("ANNOUNCEMENT_LOGIN_WITHHELD announcement=ann-1 institute=inst-1 "
                + "creator=sender-1 people=1 of=2 mode=log");
    }

    @Test
    void inLogModeAFailedLookupChangesNothing() {
        mode("log");
        recipient(OF_THE_INSTITUTE);
        when(auth.getUsersCredentialsForViewer(anyList(), anyString())).thenThrow(new IllegalStateException("no answer"));
        when(auth.getUsersCredentials(anyList())).thenReturn(List.of(login(OF_THE_INSTITUTE, "stored-1")));

        delivery.deliverAnnouncement("ann-1");

        assertThat(mails()).containsExactly("learner-1@example.com: <p>learner-1-name / stored-1</p>");
        assertThat(markerLines()).containsExactly(
                "ANNOUNCEMENT_LOGIN_LOOKUP_FAILED announcement=ann-1 people=1 mode=log error=IllegalStateException");
    }

    @Test
    void anAddressNamedInTheMailSettingsIsNotUsed() {
        medium.setMediumConfig(Map.of("subject", "Welcome", "force_to_email", "other@example.com",
                "forceToEmail", "other@example.com"));
        recipient(OF_THE_INSTITUTE);
        senderMaySee(login(OF_THE_INSTITUTE, "stored-1"));

        delivery.deliverAnnouncement("ann-1");

        assertThat(mails()).containsExactly("learner-1@example.com: <p>learner-1-name / stored-1</p>");
    }

    @Test
    void theSwitchIsEnforceUnlessTheDeploymentSaysLog() throws Exception {
        Properties settings = new Properties();
        try (InputStream in = getClass().getResourceAsStream("/application.properties")) {
            settings.load(in);
        }
        assertThat(settings.getProperty("announcement.login-tag.mode")).isEqualTo("${ANNOUNCEMENT_LOGIN_TAG_MODE:enforce}");
        assertThat(AnnouncementDeliveryService.class.getDeclaredField("loginTagMode").getAnnotation(Value.class).value())
                .isEqualTo("${announcement.login-tag.mode:enforce}");
        RecipientMessage other = recipient(NOT_THE_SENDERS);
        senderMaySee();
        for (String mode : new String[]{"enforce", "", " ", "off", null}) {
            mode(mode);
            other.setStatus(MessageStatus.PENDING);
            delivery.deliverAnnouncement("ann-1");
            assertThat(other.getStatus()).as("mode %s", mode).isEqualTo(MessageStatus.FAILED);
        }
        assertThat(mails()).isEmpty();
    }
}
