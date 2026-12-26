package vacademy.io.notification_service.features.credential_text;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentMatchers;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.PropertiesPropertySource;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.mock.env.MockEnvironment;
import vacademy.io.notification_service.features.chatbot_flow.entity.NotificationTemplate;
import vacademy.io.notification_service.features.chatbot_flow.repository.NotificationTemplateRepository;
import vacademy.io.notification_service.features.notification_log.entity.NotificationLog;
import vacademy.io.notification_service.features.send.dto.UnifiedSendRequest;
import vacademy.io.notification_service.features.send.entity.SendBatch;
import vacademy.io.notification_service.service.EmailService;
import vacademy.io.notification_service.util.LogMask;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.Callable;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.EnumSource.Mode.EXCLUDE;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@code credential-mails.text}: with {@code drop} the history holds a note in place of the text of a
 * mail recognised as one that tells a person their password, and nothing else about the mail differs.
 */
class CredentialMailTextTest {

    private static final String NOTE = EmailService.CONFIDENTIAL_NOTE;

    private static MailRig rig(String value) throws Exception {
        return new MailRig().switchedTo(value);
    }

    // ==================== Mails with a login ====================

    @ParameterizedTest
    @EnumSource
    @DisplayName("drop: a note in the row; the mail, its copies and its count are the ones of keep")
    void dropStoresANoteAndSendsTheSameMail(LoginMail kind) throws Exception {
        MailRig keep = rig("keep");
        MailRig drop = rig("drop");

        assertEquals("SENT", keep.send(kind.request));
        assertEquals("SENT", drop.send(kind.marked()));

        assertEquals(1, drop.sent.size());
        assertEquals(keep.sent, drop.sent);
        assertEquals(kind.row(kind.text), keep.row());
        assertEquals(kind.row(NOTE), drop.row());
        // Not in any value of the row, the ones left out above included.
        assertTrue(MailRig.values(keep.rows.get(0)).toString().contains(LoginMail.PASSWORD));
        assertFalse(MailRig.values(drop.rows.get(0)).toString().contains(LoginMail.PASSWORD));
        assertEquals(keep.rows.get(0).getSourceId() == null, drop.rows.get(0).getSourceId() == null);
        for (MailRig rig : List.of(keep, drop)) {
            verify(rig.usage).recordSent(MailRig.INST, kind.billed, kind == LoginMail.ENROLMENT ? 2 : 1);
        }
    }

    @ParameterizedTest
    @EnumSource(mode = EXCLUDE, names = {"WELCOME", "ENROLMENT"})
    @DisplayName("drop: the sender need not mark the mail")
    void theSenderNeedNotMarkIt(LoginMail kind) throws Exception {
        MailRig drop = rig("drop");
        assertEquals("SENT", drop.send(kind.request));
        assertEquals(kind.text, drop.sent.get(0).text());
        assertEquals(kind.row(NOTE), drop.row());
    }

    @ParameterizedTest
    @EnumSource(names = {"WELCOME", "ENROLMENT"})
    @DisplayName("a mail its sender filled in, with nothing beside it, is only told by the sender's mark")
    void aMailFilledInByItsSenderNeedsTheMark(LoginMail kind) throws Exception {
        MailRig drop = rig("drop");
        drop.send(kind.request);
        assertEquals(kind.row(kind.text), drop.row());
    }

    @ParameterizedTest
    @EnumSource
    @DisplayName("keep: a sender's mark is honoured, and without one the text is stored")
    void theSendersMarkIsHonouredWithKeep(LoginMail kind) throws Exception {
        MailRig keep = rig("keep");
        keep.send(kind.marked());
        assertEquals(kind.text, keep.sent.get(0).text());
        assertEquals(kind.row(kind.mark == LoginMail.Mark.NONE ? kind.text : NOTE), keep.row());
    }

    @Test
    @DisplayName("drop: a template looked up by its name counts like one that came with the request")
    void aTemplateLookedUpByName() throws Exception {
        String request = """
                {"instituteId":"inst-1","channel":"EMAIL","templateName":"start",
                 "recipients":[{"email":"learner@example.com","variables":{"your_password":"kestrel-42"}}],
                 "options":{"source":"WORKFLOW"}}""";
        for (String value : List.of("keep", "drop")) {
            MailRig rig = rig(value);
            NotificationTemplate template = new NotificationTemplate();
            template.setSubject("Start");
            template.setContent("<p>{{your_password}}</p>");
            when(rig.templates.findByInstituteIdAndNameAndChannelType("inst-1", "start", "EMAIL"))
                    .thenReturn(Optional.of(template));

            assertEquals("SENT", rig.send(request));

            assertEquals("<p>kestrel-42</p>", rig.sent.get(0).text());
            assertEquals("keep".equals(value) ? "<p>kestrel-42</p>" : NOTE, rig.row().get("body"));
            assertEquals(Map.of("subject", "Start", "templateName", "start"), rig.row().get("messagePayload"));
        }
    }

    /** A mail stored with its text and sent again: it comes filled in, and without its template. */
    private static String sentAgain(String source, String text) throws Exception {
        return MailRig.JSON.writeValueAsString(Map.of("instituteId", "inst-1", "channel", "EMAIL",
                "recipients", List.of(Map.of("email", "learner@example.com", "userId", "u-1")),
                "options", Map.of("emailSubject", "Welcome", "emailBody", text, "source", source)));
    }

    @ParameterizedTest
    @EnumSource
    @DisplayName("drop: a mail that comes filled in is told by the label of the sample mail in every language")
    void aMailInEveryLanguage(SampleMail sample) throws Exception {
        String login = sample.html(LoginMail.PASSWORD);
        for (String source : List.of("STUDENT_TIMELINE_RESEND", "STUDENT_SIDE_VIEW", "ADMISSION_FORM_SUBMISSION",
                "WORKFLOW")) {
            for (String value : List.of("keep", "drop")) {
                MailRig rig = rig(value);
                assertEquals("SENT", rig.send(sentAgain(source, login)));
                assertEquals(login, rig.sent.get(0).text());
                assertEquals("keep".equals(value) ? login : NOTE, rig.row().get("body"));
            }
            // What the mail says under it is about passwords and is no label.
            MailRig drop = rig("drop");
            drop.send(sentAgain(source, sample.noteHtml()));
            assertEquals(sample.noteHtml(), drop.row().get("body"));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"Meeting password: 1234", "Class password: 1234", "Zoom password: 1234",
            "Webinar password: 1234", "<b>Meeting&nbsp;password:</b> 1234"})
    @DisplayName("drop: the label of a meeting's password leaves the mail in the history")
    void theLabelOfAMeeting(String text) throws Exception {
        for (String source : List.of("STUDENT_SIDE_VIEW", "STUDENT_TIMELINE_RESEND", "WORKFLOW")) {
            MailRig drop = rig("drop");
            drop.send(sentAgain(source, "<p>" + text + "</p>"));
            assertEquals("<p>" + text + "</p>", drop.row().get("body"));
            // The same mail with a login beside it is one.
            drop = rig("drop");
            drop.send(sentAgain(source, "<p>" + text + "</p><p>Password: kestrel-42</p>"));
            assertEquals(NOTE, drop.row().get("body"));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"Contraseña", "CONTRASEÑA", "Passwd", "Pwd", "PWD"})
    @DisplayName("drop: a mail that comes filled in is told by the Spanish word and by the short forms too")
    void theSpanishWordAndTheShortForms(String label) throws Exception {
        String login = "<p>Usuario: name-1</p><p>" + label + ": kestrel-42</p>";
        for (String source : List.of("STUDENT_SIDE_VIEW", "WORKFLOW")) {
            for (String value : List.of("keep", "drop")) {
                MailRig rig = rig(value);
                assertEquals("SENT", rig.send(sentAgain(source, login)));
                assertEquals(login, rig.sent.get(0).text());
                assertEquals("keep".equals(value) ? login : NOTE, rig.row().get("body"));
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "<p>Class at 5: <a href=\"https://us02web.zoom.us/j/8123?pwd=AbC123xyz\">Join class</a></p>",
            "<p>Join the class: https://us02web.zoom.us/j/8123?pwd=AbC123xyz</p>",
            "<p>If your password is not working, write to us.</p>", "<p>Your password is the same as before.</p>",
            "<p>You can choose a <a href=\"https://learner.example.com/p\">new password</a> here.</p>",
            "<h2>Your password</h2><p>Reset it here.</p>"})
    @DisplayName("drop: the link to a meeting, and a label with no password after it, leave the mail in the history")
    void aMailThatShowsNoPassword(String text) throws Exception {
        for (String source : List.of("STUDENT_SIDE_VIEW", "STUDENT_TIMELINE_RESEND", "WORKFLOW")) {
            MailRig drop = rig("drop");
            drop.send(sentAgain(source, text));
            assertEquals(text, drop.row().get("body"));
            // The same mail with a login beside it is one.
            drop = rig("drop");
            drop.send(sentAgain(source, text + "<p>Password: kestrel-42</p>"));
            assertEquals(NOTE, drop.row().get("body"));
        }
    }

    @Test
    @DisplayName("drop: a label with words before it, in a table, tells a login mail")
    void aLabelWithWordsBeforeIt() throws Exception {
        String login = "<table><tr><td>Username</td> <td> <span>name-1</span> </td></tr>"
                + "<tr><td style=\"color:#555\">Temporary Password</td> <td> <span>kestrel-42</span> </td></tr></table>";
        for (String source : List.of("STUDENT_SIDE_VIEW", "WORKFLOW")) {
            for (String value : List.of("keep", "drop")) {
                MailRig rig = rig(value);
                assertEquals("SENT", rig.send(sentAgain(source, login)));
                assertEquals(login, rig.sent.get(0).text());
                assertEquals("keep".equals(value) ? login : NOTE, rig.row().get("body"));
            }
        }
    }

    @Test
    @DisplayName("read by its words, a mail is a login mail when a password stands after a label")
    void readByItsWords() {
        assertEquals(KeptText.NOTE, CredentialMailText.read("Welcome", "<p>Password: kestrel-42</p>"));
        assertEquals(KeptText.NOTE_WITHOUT_SUBJECT, CredentialMailText.read("Password: kestrel-42", "<p>Class at 5</p>"));
        assertEquals(KeptText.FULL, CredentialMailText.read("Class at 5", "<p>https://zoom.us/j/8123?pwd=AbC123xyz</p>"));
        assertEquals(KeptText.FULL,
                CredentialMailText.read("Your password", "<p>If your password is not working, write to us.</p>"));
        assertEquals(KeptText.FULL, CredentialMailText.read("Welcome", "<table><tr><td>Password</td><td></td></tr></table>"));
        // a row of a mail builder: each cell in tables of its own
        String toTheNextCell = "</div></td></tr></tbody></table></td></tr></tbody></table></div><!--[if mso]></td><td><![endif]-->"
                + "<div><table><tbody><tr><td><table><tbody><tr><td><div><strong>";
        assertEquals(KeptText.NOTE, CredentialMailText.read("Welcome",
                "<td><div>Temporary Password:" + toTheNextCell + "kestrel-42</strong></div></td>"));
        assertEquals(KeptText.FULL, CredentialMailText.read("Welcome",
                "<td><div>Temporary Password:" + toTheNextCell + "Sent by text message</strong></div></td>"));
        assertEquals(KeptText.FULL, CredentialMailText.read(null, null));
    }

    @Test
    @DisplayName("drop: the passcode of an invitation leaves the mail in the history")
    void thePasscodeOfAnInvitation() throws Exception {
        String invitation = "<p>Meeting ID: 123 456</p><p>Passcode: 4411</p>";
        for (String source : List.of("STUDENT_SIDE_VIEW", "WORKFLOW")) {
            MailRig drop = rig("drop");
            drop.send(sentAgain(source, invitation));
            assertEquals(invitation, drop.row().get("body"));
        }
    }

    @Test
    @DisplayName("drop: a subject that shows the password is left out of the row, and only of the row")
    void aSubjectThatShowsThePassword() throws Exception {
        String request = """
                {"instituteId":"inst-1","channel":"EMAIL","recipients":[{"email":"learner@example.com",
                  "variables":{"name":"Person One","password":"kestrel-42"}}],
                 "options":{"emailSubject":"{{name}}: {{password}}","emailBody":"<p>Hi {{name}}</p>","source":"WORKFLOW"}}""";
        MailRig keep = rig("keep");
        MailRig drop = rig("drop");
        keep.send(request);
        drop.send(request);

        assertTrue(drop.sent.get(0).message().contains("Subject: Person One: kestrel-42"));
        assertEquals(keep.sent, drop.sent);
        assertEquals(Map.of("subject", "Person One: kestrel-42"), keep.row().get("messagePayload"));
        assertEquals(Map.of("subject", "Login details"), drop.row().get("messagePayload"));
        assertEquals(NOTE, drop.row().get("body"));
        assertFalse(MailRig.values(drop.rows.get(0)).toString().contains(LoginMail.PASSWORD));
    }

    @ParameterizedTest
    @CsvSource({"Hello, <p>Login:{{password}}2024</p>, Hello", "Login:{{password}}2024, <p>Hello</p>, Login details"})
    @DisplayName("drop: a tag for a password tells by itself, also where its value stands within a longer word")
    void aTagTellsByItself(String subject, String text, String stored) throws Exception {
        MailRig drop = rig("drop");
        drop.send("""
                {"instituteId":"inst-1","channel":"EMAIL","recipients":[{"email":"learner@example.com",
                  "variables":{"password":"kestrel-42"}}],
                 "options":{"emailSubject":"%s","emailBody":"%s","source":"WORKFLOW"}}""".formatted(subject, text));

        assertTrue(drop.sent.get(0).message().contains("Subject: " + subject.replace("{{password}}", "kestrel-42")));
        assertEquals(text.replace("{{password}}", "kestrel-42"), drop.sent.get(0).text());
        assertEquals(Map.of("subject", stored), drop.row().get("messagePayload"));
        assertEquals(NOTE, drop.row().get("body"));
    }

    @Test
    @DisplayName("drop: several people in one request are looked at one by one")
    void severalPeopleInOneRequest() throws Exception {
        MailRig drop = rig("drop");
        drop.send("""
                {"instituteId":"inst-1","channel":"EMAIL","recipients":[
                  {"email":"one@example.com","variables":{"password":"kestrel-42"}},
                  {"email":"two@example.com","variables":{"password":"heron-17"}},
                  {"email":"three@example.com","variables":{"name":"Person Three"}}],
                 "options":{"emailSubject":"Hello","emailBody":"<p>kestrel-42 is what one of you uses</p>",
                            "source":"WORKFLOW"}}""");
        assertEquals(List.of(NOTE, "<p>kestrel-42 is what one of you uses</p>", "<p>kestrel-42 is what one of you uses</p>"),
                drop.rows.stream().map(row -> row.getBody()).toList());
    }

    @Test
    @DisplayName("drop: a staff member's login stays on its own way: a note, sent at once, no copies of the caller")
    void aStaffMembersLogin() throws Exception {
        String request = LoginMail.WELCOME.request
                .replace("\"source\"", "\"confidential\":true,\"cc\":[\"third@example.com\"],\"source\"");
        for (String value : List.of("keep", "drop")) {
            MailRig rig = rig(value).oneMailADay(true);
            assertEquals("SENT", rig.send(request));
            assertEquals(LoginMail.WELCOME.text, rig.sent.get(0).text());
            assertFalse(rig.sent.get(0).message().contains("third@example.com"));
            assertEquals(NOTE, rig.row().get("body"));
        }
    }

    @ParameterizedTest
    @CsvSource({
            "drop, Login {{password}}, Login details",
            "keep, Login {{password}}, Login kestrel-42",
            "drop, Welcome {{name}}, Welcome Person One"})
    @DisplayName("a confidential mail whose subject shows the password: with drop the row does not have that subject")
    void aConfidentialMailWithThePasswordInItsSubject(String value, String subject, String stored) throws Exception {
        MailRig rig = rig(value).oneMailADay(true);
        assertEquals("SENT", rig.send("""
                {"instituteId":"inst-1","channel":"EMAIL","recipients":[{"email":"teacher@example.com",
                  "variables":{"name":"Person One","password":"kestrel-42"}}],
                 "options":{"emailSubject":"%s","emailBody":"<p>{{password}}</p>","source":"auth-service",
                            "confidential":true}}""".formatted(subject)));
        String sent = subject.replace("{{password}}", "kestrel-42").replace("{{name}}", "Person One");
        assertTrue(rig.sent.get(0).message().contains("Subject: " + sent));
        assertEquals("<p>kestrel-42</p>", rig.sent.get(0).text());
        assertEquals(Map.of("subject", stored), rig.row().get("messagePayload"));
        assertEquals(NOTE, rig.row().get("body"));
    }

    @Test
    @DisplayName("a mail of which only the text is confidential keeps the copies its caller asked for")
    void onlyTheTextIsConfidential() throws Exception {
        String request = LoginMail.WELCOME.marked().replace("\"source\"", "\"cc\":[\"third@example.com\"],\"source\"");
        for (String value : List.of("keep", "drop")) {
            MailRig rig = rig(value);
            rig.send(request);
            assertTrue(rig.sent.get(0).message().contains("Bcc: third@example.com"));
            assertEquals(NOTE, rig.row().get("body"));
        }
    }

    // ==================== The option on its way ====================

    @ParameterizedTest
    @ValueSource(strings = {"keep", "drop"})
    @DisplayName("a send to more than a hundred people is stored first, with the option, and leaves a note for each")
    void aSendToMoreThanAHundredPeople(String value) throws Exception {
        UnifiedSendRequest request = MailRig.JSON.readValue(LoginMail.WELCOME.marked(), UnifiedSendRequest.class);
        request.setRecipients(IntStream.rangeClosed(1, 101).mapToObj(i -> UnifiedSendRequest.Recipient.builder()
                .email("learner-" + i + "@example.com").build()).toList());
        MailRig rig = rig(value);
        List<SendBatch> stored = new ArrayList<>();
        when(rig.batches.save(any())).thenAnswer(inv -> {
            stored.add(inv.getArgument(0));
            return inv.getArgument(0);
        });
        when(rig.batches.findById(any())).thenAnswer(inv -> stored.stream().findFirst());
        when(rig.batches.claimBatch(any(), any())).thenReturn(1);

        assertEquals("PROCESSING", rig.send.send(request).getStatus());

        assertTrue(stored.get(0).getRequestPayload().contains("\"confidentialTextOnly\":true"));
        assertEquals(Collections.nCopies(101, LoginMail.WELCOME.text), rig.sent.stream().map(MailRig.Sent::text).toList());
        assertEquals(Collections.nCopies(101, NOTE), rig.rows.stream().map(NotificationLog::getBody).toList());
    }

    @Test
    @DisplayName("an option this service does not know is passed over: a caller can be a version ahead")
    void anOptionOfALaterVersion() throws Exception {
        String request = LoginMail.WELCOME.marked().replace("confidentialTextOnly", "anOptionOfALaterVersion");
        // As Spring Boot reads a request here: no property of this service changes that.
        UnifiedSendRequest read = Jackson2ObjectMapperBuilder.json().build().readValue(request, UnifiedSendRequest.class);
        try (InputStream in = getClass().getResourceAsStream("/application.properties")) {
            Properties declared = new Properties();
            declared.load(in);
            assertTrue(declared.stringPropertyNames().stream().noneMatch(name -> name.startsWith("spring.jackson")));
        }

        MailRig rig = rig("keep");
        assertEquals("SENT", rig.send.send(read).getResults().get(0).getStatus());
        assertEquals(LoginMail.WELCOME.text, rig.sent.get(0).text());
        assertEquals(NOTE, rig.row().get("body"));
    }

    // ==================== Other mails ====================

    @ParameterizedTest
    @ValueSource(strings = {
            // no login at all
            """
            {"emailSubject":"Class today","emailBody":"<p>Class at 5</p>","source":"WORKFLOW"}""",
            // a link to choose a password, and talk about one
            """
            {"emailSubject":"Reset","emailBody":"<p>Forgot your password? {{reset_password_link}}</p>",
             "source":"event:LEARNER_PASSWORD_RESET"}""",
            // the password of a class, not of a person
            """
            {"emailSubject":"Class","emailBody":"<p>Meeting password: {{meeting_password}} {{live_class_password}}</p>",
             "source":"WORKFLOW"}""",
            // a form that was sent without opening an account
            """
            {"emailSubject":"Thank you","emailBody":"<p>We have your form. Choose a password later.</p>",
             "source":"ADMISSION_FORM_SUBMISSION"}""",
            // an ordinary mail sent again, and one sent from a learner's profile
            """
            {"emailSubject":"Class today","emailBody":"<p>Class at 5</p>","source":"STUDENT_TIMELINE_RESEND"}""",
            """
            {"emailSubject":"Class today","emailBody":"<p>Class at 5. Forgot your password? Ask us.</p>",
             "source":"STUDENT_SIDE_VIEW"}""",
            // a number that only begins or ends like the password
            """
            {"emailSubject":"Order kestrel-421","emailBody":"<p>Your order: 2kestrel-42 and kestrel-421</p>",
             "source":"WORKFLOW"}""",
            // the test of an announcement shows no password
            """
            {"emailSubject":"[Test] Login","emailBody":"<p>Password: ********</p>","source":"announcement-test-send"}"""})
    @DisplayName("drop: a mail that tells nobody a password is stored as with keep")
    void otherMailsAreStored(String options) throws Exception {
        String request = """
                {"instituteId":"inst-1","channel":"EMAIL","recipients":[{"email":"learner@example.com",
                  "variables":{"name":"Person One","password":"kestrel-42","meeting_password":"heron-17",
                               "live_class_password":"heron-18","reset_password_link":"https://learner.example.com/r"}}],
                 "options":%s}""".formatted(options);
        MailRig keep = rig("keep");
        MailRig drop = rig("drop");
        keep.send(request);
        drop.send(request);
        assertEquals(keep.sent, drop.sent);
        assertEquals(keep.row(), drop.row());
        assertEquals(drop.sent.get(0).text(), drop.row().get("body"));
    }

    @ParameterizedTest
    @CsvSource({"password,true", "PASSWORD,true", "user_password,true", "userPassword,true", "your_password,true",
            "guardian_password,true", "parentPassword,true", "' password ',true", "new password,true", "login_pwd,true",
            "student_class_password,true", "classroom_password,true", "zoomers_password,true", "myZoomPassword,true",
            "passwd,true", "passcode,true", "pass,true", "user_pass,true", "loginPasscode,true", "USER-PASSWD,true",
            "reset_password_link,false", "password_hint,false", "username,false", "trespass,false", "compass,false",
            "pass_type,false", "passport,false", "meeting_password,false", "live_class_password,false",
            "class_password,false", "session_password,false", "zoomPassword,false", "zoompassword,false",
            "liveclasspassword,false", "webinar_pwd,false", "room_password,false", "zoom_passcode,false",
            "meetingPasscode,false", "'',false"})
    @DisplayName("the names that mean the password of an account")
    void namesThatMeanAPassword(String name, boolean means) {
        assertEquals(means, PasswordTags.isPassword(name));
        assertEquals(means, PasswordTags.usedIn("<p>{{" + name + "}}</p>"));
        assertFalse(PasswordTags.usedIn("<p>" + name + "</p>"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "kestrel-42|true",
            "<b>kestrel-42</b>|true",
            "Password:kestrel-42.|true",
            "Order kestrel-421, login kestrel-42|true",
            "Order kestrel-421|false",
            "Order 7kestrel-42|false",
            "Kestrel-42|false"})
    @DisplayName("a password is shown where it stands as a word of its own")
    void aPasswordIsAWordOfItsOwn(String text, boolean shown) {
        assertEquals(shown, PasswordTags.shownIn(text, Map.of("name", "Person One", "password", LoginMail.PASSWORD)));
        assertFalse(PasswordTags.shownIn(text, Map.of("code", LoginMail.PASSWORD)));
    }

    @Test
    @DisplayName("a password that is not there is shown nowhere")
    void anEmptyPasswordIsShownNowhere() {
        Map<String, String> variables = new java.util.HashMap<>(Map.of("password", " "));
        variables.put("user_password", null);
        assertFalse(PasswordTags.shownIn("Hello Person One", variables));
        assertFalse(PasswordTags.shownIn(null, Map.of("password", LoginMail.PASSWORD)));
        assertFalse(PasswordTags.shownIn("kestrel-42", null));
    }

    // ==================== The switch ====================

    @Test
    @DisplayName("only the word drop drops; any other value keeps")
    void onlyTheWordDropDrops() {
        for (String value : List.of("drop", " DROP ", "Drop")) {
            assertTrue(new CredentialMailText(value).drops(), value);
        }
        for (String value : Arrays.asList("keep", null, "", " ", "true", "dropped", "off", "enforce")) {
            assertFalse(new CredentialMailText(value).drops(), "value: " + value);
        }
        assertFalse(CredentialMailText.keeping().drops());
    }

    @Test
    @DisplayName("each switch writes its value once at start, and a send writes nothing about it")
    void theValuesInUseAreWrittenAtStart() throws Exception {
        List<String> lines = linesOf(CredentialMailText.class.getPackageName(), () -> {
            MailRig rig = rig("drop");
            rig.send(LoginMail.CREDENTIALS_SHARED.request);
            assertEquals(NOTE, rig.row().get("body"));
            new CredentialMailText("anything else");
            NotificationTemplateRepository templates = mock(NotificationTemplateRepository.class);
            new CredentialWhatsAppText("drop", templates);
            return new CredentialWhatsAppText("keep", templates);
        });
        assertEquals(List.of("INFO credential-mails.text=drop", "INFO credential-mails.text=keep",
                "INFO credential-messages.whatsapp-text=drop", "INFO credential-messages.whatsapp-text=keep"), lines);
    }

    @ParameterizedTest
    @EnumSource
    @DisplayName("no log line of a send has the password, with either value of the switch")
    void theLogLinesOfASend(LoginMail kind) throws Exception {
        String request = kind.request.replace("\"options\":{", "\"options\":{\"previewText\":\"Login: kestrel-42\",");
        for (String value : List.of("keep", "drop")) {
            MailRig rig = rig(value);
            List<String> lines = linesOf("vacademy.io.notification_service", () -> rig.send(request));

            assertTrue(rig.sent.get(0).text().contains("Login: kestrel-42"));
            assertTrue(lines.contains("INFO Preview text for email: 17 characters"), lines::toString);
            String address = MailRig.JSON.readTree(request).at("/recipients/0/email").asText();
            assertTrue(lines.stream().anyMatch(line -> line.contains(LogMask.email(address))), lines::toString);
            for (String line : lines) {
                assertFalse(line.contains(LoginMail.PASSWORD), line);
            }
        }
    }

    @Test
    @DisplayName("the line of a mail with files has its address masked")
    void theLineOfAMailWithFiles() throws Exception {
        MailRig rig = rig("keep");
        List<String> lines = linesOf("vacademy.io.notification_service",
                () -> rig.send(LoginMail.PARTNER_WELCOME.request));
        assertTrue(lines.contains("INFO Preparing to send email with attachments to: p•••@example.com"), lines::toString);
    }

    /** What is written below this logger while {@code action} runs, at any level. */
    private static List<String> linesOf(String loggerName, Callable<?> action) throws Exception {
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        Logger logger = (Logger) LoggerFactory.getLogger(loggerName);
        Level before = logger.getLevel();
        logger.setLevel(Level.TRACE);
        logger.addAppender(appender);
        try {
            action.call();
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(before);
        }
        return appender.list.stream().map(event -> event.getLevel() + " " + event.getFormattedMessage()).toList();
    }

    @ParameterizedTest
    @CsvSource({"credential-mails.text,CREDENTIAL_MAILS_TEXT", "credential-messages.whatsapp-text,CREDENTIAL_WHATSAPP_TEXT"})
    @DisplayName("the value is keep unless the deployment sets the variable")
    void keepUnlessTheDeploymentSaysOtherwise(String property, String variable) throws Exception {
        Properties declared = new Properties();
        try (InputStream in = getClass().getResourceAsStream("/application.properties")) {
            declared.load(in);
        }
        assertEquals("${" + variable + ":keep}", declared.getProperty(property));

        Class<?> type = property.startsWith("credential-mails") ? CredentialMailText.class : CredentialWhatsAppText.class;
        String read = Stream.of(type.getConstructors()).filter(c -> c.isAnnotationPresent(Autowired.class))
                .findFirst().orElseThrow().getParameters()[0].getAnnotation(Value.class).value();
        assertEquals("${" + property + ":keep}", read);
        MockEnvironment deployment = new MockEnvironment();
        deployment.getPropertySources().addLast(new PropertiesPropertySource("application", declared));
        assertEquals("keep", deployment.resolveRequiredPlaceholders(read));
        deployment.setProperty(variable, "drop");
        assertEquals("drop", deployment.resolveRequiredPlaceholders(read));
    }

    @Test
    @DisplayName("the option beside confidential is only written into a request that sets it")
    void theOptionIsOnlyWrittenWhenItIsSet() throws Exception {
        assertFalse(MailRig.JSON.writeValueAsString(UnifiedSendRequest.SendOptions.builder().confidential(true).build())
                .contains("confidentialTextOnly"));
        assertTrue(MailRig.JSON.writeValueAsString(UnifiedSendRequest.SendOptions.builder().confidentialTextOnly(true).build())
                .contains("\"confidentialTextOnly\":true"));
    }

    @Test
    @DisplayName("the sentence of the note is the one a resend is refused by")
    void theSentenceOfTheNote() {
        assertTrue(NOTE.contains("This email contained login details. Its text is not kept."));
    }

    @Test
    @DisplayName("the files of a mail stay stored beside its row")
    void theFilesStayStored() throws Exception {
        MailRig drop = rig("drop");
        drop.send(LoginMail.PARTNER_WELCOME.request);
        assertEquals(NOTE, drop.row().get("body"));
        verify(drop.files).save(any(), ArgumentMatchers.<Map<String, byte[]>>argThat(
                files -> files.containsKey("certificate.pdf")));
    }
}
