package vacademy.io.notification_service.features.credential_text;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import vacademy.io.notification_service.features.email_billing.EmailBillingClass;

import java.util.Map;
import java.util.TreeMap;

/** Every kind of mail that carries a person's password, as its sender hands it over. */
enum LoginMail {

    /** auth-service fills its own mails in: no tag and no variable tells them from other mail. */
    WELCOME(Mark.TEXT_ONLY, EmailBillingClass.FREE, "Welcome", "<p>name-1 / kestrel-42</p>", """
            {"instituteId":"inst-1","channel":"EMAIL","recipients":[{"email":"learner@example.com"}],
             "options":{"emailSubject":"Welcome","emailBody":"<p>name-1 / kestrel-42</p>",
                        "emailType":"UTILITY_EMAIL","billingClass":"FREE","source":"auth-service"}}"""),

    ENROLMENT(Mark.TEXT_ONLY, EmailBillingClass.FREE, "You are enrolled", "<p>name-1 / kestrel-42</p>", """
            {"instituteId":"inst-1","channel":"EMAIL","recipients":[{"email":"learner@example.com"}],
             "options":{"emailSubject":"You are enrolled","emailBody":"<p>name-1 / kestrel-42</p>",
                        "emailType":"UTILITY_EMAIL","billingClass":"FREE","source":"LEARNER_ENROLL"}}"""),

    LOGINS_OF_A_BATCH(Mark.TEXT_ONLY, EmailBillingClass.FREE, "Your login", "<p>Hi, name-1 kestrel-42 https://learner.example.com</p>", """
            {"instituteId":"inst-1","channel":"EMAIL","recipients":[{"email":"learner@example.com","userId":"u-1",
              "variables":{"greeting":"Hi,","username":"name-1","password":"kestrel-42",
                           "login_url":"https://learner.example.com"}}],
             "options":{"emailSubject":"Your login","emailBody":"<p>{{greeting}} {{username}} {{password}} {{login_url}}</p>",
                        "emailType":"UTILITY_EMAIL","billingClass":"FREE","source":"USER_CREDENTIALS","sourceId":"job-1"}}"""),

    /** admin-core's events hand over the template of the institute and the variables. */
    CREDENTIALS_SHARED(Mark.CONFIDENTIAL, EmailBillingClass.FREE, "Login of Person One", "<p>name-1 / kestrel-42</p>", """
            {"instituteId":"inst-1","channel":"EMAIL","templateName":"login_details","languageCode":"en",
             "recipients":[{"email":"learner@example.com","userId":"u-1","name":"Person One",
              "variables":{"user_full_name":"Person One","user_name":"name-1","username":"name-1",
                           "user_password":"kestrel-42","userPassword":"kestrel-42","password":"kestrel-42"}}],
             "options":{"emailSubject":"Login of {{user_full_name}}","emailBody":"<p>{{username}} / {{password}}</p>",
                        "emailType":"UTILITY_EMAIL","source":"event:LEARNER_CREDENTIALS_SHARED","sourceId":"inst-1"}}"""),

    GUARDIAN_ACCOUNT(Mark.CONFIDENTIAL, EmailBillingClass.FREE, "Your account", "<p>name-2 / kestrel-42</p>", """
            {"instituteId":"inst-1","channel":"EMAIL","templateName":"guardian_account","languageCode":"en",
             "recipients":[{"email":"guardian@example.com",
              "variables":{"user_name":"name-2","user_password":"kestrel-42","userPassword":"kestrel-42"}}],
             "options":{"emailSubject":"Your account","emailBody":"<p>{{user_name}} / {{user_password}}</p>",
                        "emailType":"UTILITY_EMAIL","source":"event:GUARDIAN_ACCOUNT_CREATED","sourceId":"inst-1"}}"""),

    ENROLMENT_NOTICE(Mark.NONE, EmailBillingClass.FREE, "Welcome to School", "<p>name-1 / kestrel-42</p>", """
            {"instituteId":"inst-1","channel":"EMAIL","recipients":[{"email":"learner@example.com","userId":"u-1",
              "variables":{"STUDENT_NAME":"Person One","USERNAME":"name-1","PASSWORD":"kestrel-42"}}],
             "options":{"emailSubject":"Welcome to School","emailBody":"<p>{{USERNAME}} / {{PASSWORD}}</p>",
                        "emailType":"UTILITY_EMAIL","source":"INSTITUTE","sourceId":"inst-1"}}"""),

    /** These arrive filled in, with or without a login. */
    ADMISSION(Mark.NONE, EmailBillingClass.BILLABLE, "Admission", "<div>Password: <span class='cred-val'>kestrel-42</span></div>", """
            {"instituteId":"inst-1","channel":"EMAIL","recipients":[{"email":"guardian@example.com"}],
             "options":{"emailSubject":"Admission",
                        "emailBody":"<div>Password: <span class='cred-val'>kestrel-42</span></div>",
                        "emailType":"UTILITY_EMAIL","source":"ADMISSION_FORM_SUBMISSION"}}"""),

    APPLICATION(Mark.NONE, EmailBillingClass.BILLABLE, "Application",
            "<p><span class='detail-label'>Password:</span> <span class='detail-value'>kestrel-42</span></p>", """
            {"instituteId":"inst-1","channel":"EMAIL","recipients":[{"email":"guardian@example.com"}],
             "options":{"emailSubject":"Application",
                        "emailBody":"<p><span class='detail-label'>Password:</span> <span class='detail-value'>kestrel-42</span></p>",
                        "emailType":"UTILITY_EMAIL","source":"APPLICATION_FORM_SUBMISSION"}}"""),

    ENQUIRY(Mark.NONE, EmailBillingClass.BILLABLE, "Enquiry", "<p style='margin: 5px 0;'><strong>Password:</strong> kestrel-42</p>", """
            {"instituteId":"inst-1","channel":"EMAIL","recipients":[{"email":"guardian@example.com"}],
             "options":{"emailSubject":"Enquiry",
                        "emailBody":"<p style='margin: 5px 0;'><strong>Password:</strong> kestrel-42</p>",
                        "emailType":"UTILITY_EMAIL","source":"ENQUIRY_FORM_SUBMISSION"}}"""),

    PARTNER_WELCOME(Mark.NONE, EmailBillingClass.BILLABLE, "Welcome to School", "<p>name-3 / kestrel-42</p>", """
            {"instituteId":"inst-1","channel":"EMAIL","recipients":[{"email":"partner@example.com","userId":"u-3",
              "variables":{},"attachments":[{"filename":"certificate.pdf","contentBase64":"JVBERi0="}]}],
             "options":{"emailSubject":"Welcome to School","emailBody":"<p>name-3 / kestrel-42</p>",
                        "emailType":"UTILITY_EMAIL","source":"SUB_ORG_PARTNER_WELCOME","sourceId":"org-1"}}"""),

    /** An automation of the institute, with the tag of its own template. */
    AUTOMATION(Mark.NONE, EmailBillingClass.FREE, "Start here", "<p>Dear Person One, your password: kestrel-42</p>", """
            {"instituteId":"inst-1","channel":"EMAIL","recipients":[{"email":"learner@example.com","userId":"u-1",
              "variables":{"name":"Person One","user_password":"kestrel-42"}}],
             "options":{"emailSubject":"Start here","emailBody":"<p>Dear {{name}}, your password: {{user_password}}</p>",
                        "emailType":"UTILITY_EMAIL","source":"WORKFLOW","sourceId":"wf-1","logTemplateName":"Start"}}"""),

    /** An automation that fills the text in itself and hands its values over beside it. */
    AUTOMATION_FILLED_IN(Mark.NONE, EmailBillingClass.BILLABLE, "Start here", "<p>Use kestrel-42 to enter</p>", """
            {"instituteId":"inst-1","channel":"EMAIL","recipients":[{"email":"learner@example.com","userId":"u-1",
              "variables":{"fullName":"Person One","password":"kestrel-42"}}],
             "options":{"emailSubject":"Start here","emailBody":"<p>Use kestrel-42 to enter</p>",
                        "emailType":"UTILITY_EMAIL","source":"WORKFLOW","sourceId":"wf-1"}}"""),

    /** An automation whose template has a tag of a name of its own, fed from the data of the run. */
    AUTOMATION_BY_ANOTHER_TAG(Mark.NONE, EmailBillingClass.BILLABLE, "Start here",
            "<p>Dear Person One, your password: kestrel-42</p>", """
            {"instituteId":"inst-1","channel":"EMAIL","recipients":[{"email":"learner@example.com","userId":"u-1",
              "variables":{"name":"Person One","login_code":"kestrel-42","instituteName":"School"}}],
             "options":{"emailSubject":"Start here","emailBody":"<p>Dear {{name}}, your password: {{login_code}}</p>",
                        "emailType":"UTILITY_EMAIL","source":"WORKFLOW","sourceId":"send_email_node_batch",
                        "logTemplateName":"Start"}}"""),

    /** An automation whose step has the text typed in, and takes the password from the data of the run. */
    AUTOMATION_TYPED_IN(Mark.NONE, EmailBillingClass.BILLABLE, "Start here",
            "<p>Dear Person One, your password: kestrel-42</p>", """
            {"instituteId":"inst-1","channel":"EMAIL","recipients":[{"email":"learner@example.com","userId":"u-1",
              "variables":{"fullName":"Person One","instituteName":"School"}}],
             "options":{"emailSubject":"Start here","emailBody":"<p>Dear Person One, your password: kestrel-42</p>",
                        "emailType":"UTILITY_EMAIL","source":"WORKFLOW","sourceId":"send_email_node_batch"}}"""),

    SENT_FROM_THE_PROFILE(Mark.NONE, EmailBillingClass.BILLABLE, "Your login", "<p>kestrel-42</p>", """
            {"instituteId":"inst-1","channel":"EMAIL","recipients":[{"email":"learner@example.com","userId":"u-1",
              "variables":{"password":"kestrel-42"}}],
             "options":{"emailSubject":"Your login","emailBody":"<p>kestrel-42</p>",
                        "emailType":"UTILITY_EMAIL","source":"STUDENT_SIDE_VIEW"}}"""),

    /** The same from a template whose tag has a name of its own: the words around it tell. */
    SENT_FROM_THE_PROFILE_BY_ANOTHER_TAG(Mark.NONE, EmailBillingClass.BILLABLE, "Your login", "<p>Password: <b>kestrel-42</b></p>", """
            {"instituteId":"inst-1","channel":"EMAIL","recipients":[{"email":"learner@example.com","userId":"u-1",
              "variables":{"code":"kestrel-42"}}],
             "options":{"emailSubject":"Your login","emailBody":"<p>Password: <b>kestrel-42</b></p>",
                        "emailType":"UTILITY_EMAIL","source":"STUDENT_SIDE_VIEW"}}"""),

    /** A mail stored with its text, sent again from the history. */
    SENT_AGAIN(Mark.NONE, EmailBillingClass.BILLABLE, "Your login", "<p>Username is name-1 and password is <b>kestrel-42</b></p>", """
            {"instituteId":"inst-1","channel":"EMAIL","languageCode":"en",
             "recipients":[{"email":"learner@example.com","userId":"u-1"}],
             "options":{"emailSubject":"Your login",
                        "emailBody":"<p>Username is name-1 and password is <b>kestrel-42</b></p>",
                        "source":"STUDENT_TIMELINE_RESEND","sourceId":"r-1","logTemplateName":"Login",
                        "originType":"ADMIN_RESEND","originId":"a-1","originName":"Person Nine"}}"""),

    /** Its row alone carries the ids of the send. */
    ENGAGEMENT(Mark.NONE, EmailBillingClass.EXCLUDED, "Come back", "<p>name-1 / kestrel-42</p>", """
            {"instituteId":"inst-1","channel":"EMAIL","recipients":[{"email":"learner@example.com","userId":"u-1",
              "variables":{"username":"name-1","password":"kestrel-42"}}],
             "options":{"emailSubject":"Come back","emailBody":"<p>{{username}} / {{password}}</p>",
                        "emailType":"UTILITY_EMAIL","source":"ENGAGEMENT_ENGINE","sourceId":"action-1"}}""");

    /** What the sender adds when its own switch says so. */
    enum Mark { NONE, TEXT_ONLY, CONFIDENTIAL }

    static final String PASSWORD = "kestrel-42";

    final Mark mark;
    final EmailBillingClass billed;
    final String subject;
    final String text;
    final String request;

    LoginMail(Mark mark, EmailBillingClass billed, String subject, String text, String request) {
        this.mark = mark;
        this.billed = billed;
        this.subject = subject;
        this.text = text;
        this.request = request;
    }

    /** The request of a sender whose own switch says drop. */
    String marked() throws Exception {
        ObjectNode marked = (ObjectNode) MailRig.JSON.readTree(request);
        ObjectNode options = (ObjectNode) marked.get("options");
        if (mark != Mark.NONE) options.put("confidential", true);
        if (mark == Mark.TEXT_ONLY) options.put("confidentialTextOnly", true);
        return marked.toString();
    }

    /** What is stored of it, as {@link MailRig#row} reads it, with {@code body} for its text. */
    Map<String, Object> row(String body) throws Exception {
        JsonNode recipient = MailRig.JSON.readTree(request).get("recipients").get(0);
        Map<String, Object> payload = new TreeMap<>(Map.of("subject", subject));
        Map<String, Object> row = new TreeMap<>(Map.of("notificationType", "EMAIL", "source", "unified-send",
                "channelId", recipient.get("email").asText(), "instituteId", MailRig.INST,
                "senderBusinessChannelId", "noreply@example.com", "body", body, "messagePayload", payload));
        switch (this) {
            case CREDENTIALS_SHARED -> payload.put("templateName", "login_details");
            case GUARDIAN_ACCOUNT -> payload.put("templateName", "guardian_account");
            case AUTOMATION, AUTOMATION_BY_ANOTHER_TAG -> payload.put("templateName", "Start");
            case SENT_AGAIN -> payload.putAll(Map.of("templateName", "Login", "originType", "ADMIN_RESEND",
                    "originId", "a-1", "originName", "Person Nine"));
            case ENGAGEMENT -> row.putAll(Map.of("source", "ENGAGEMENT_ENGINE", "correlationId", "action-1",
                    "userId", "u-1"));
            default -> { }
        }
        return row;
    }
}
