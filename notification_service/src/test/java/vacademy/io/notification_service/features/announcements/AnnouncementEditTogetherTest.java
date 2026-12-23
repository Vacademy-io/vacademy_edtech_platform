package vacademy.io.notification_service.features.announcements;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import vacademy.io.notification_service.features.announcements.dto.CreateAnnouncementRequest;
import vacademy.io.notification_service.features.announcements.entity.Announcement;
import vacademy.io.notification_service.features.announcements.entity.RichTextData;
import vacademy.io.notification_service.features.announcements.enums.AnnouncementStatus;
import vacademy.io.notification_service.features.announcements.repository.AnnouncementRepository;
import vacademy.io.notification_service.features.announcements.repository.RichTextDataRepository;
import vacademy.io.notification_service.features.announcements.service.AnnouncementService;
import vacademy.io.notification_service.features.notification_log.repository.NotificationLogRepository;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Two requests about one announcement at the same time: whose it is afterwards. */
@SpringBootTest
@ActiveProfiles("test")
class AnnouncementEditTogetherTest {

    @Autowired private AnnouncementService service;
    @Autowired private AnnouncementRepository announcements;
    @Autowired private RichTextDataRepository texts;
    @Autowired private PlatformTransactionManager transactions;
    // Its delivery counts, which are part of the answer to an edit, need PostgreSQL.
    @MockBean private NotificationLogRepository history;

    private TransactionTemplate first;
    private TransactionTemplate another;
    private String id;

    @BeforeEach
    void setUp() {
        first = new TransactionTemplate(transactions);
        another = new TransactionTemplate(transactions);
        another.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        Announcement made = new Announcement();
        made.setTitle("t");
        made.setInstituteId("i");
        made.setCreatedBy("author");
        made.setStatus(AnnouncementStatus.DRAFT);
        made.setRichTextId(texts.save(new RichTextData("html", "<p>Welcome</p>")).getId());
        id = announcements.save(made).getId();
    }

    private static CreateAnnouncementRequest edit(String userId, String text) {
        CreateAnnouncementRequest request = new CreateAnnouncementRequest();
        request.setCreatedBy(userId);
        request.setCreatedByRole("TEACHER");
        request.setContent(new CreateAnnouncementRequest.RichTextDataRequest("html", text));
        request.setRecipients(List.of());
        request.setModes(List.of());
        return request;
    }

    @Test
    void aStatusChangeThatReadTheRowEarlierKeepsTheNewCreator() {
        first.executeWithoutResult(status -> {
            Announcement read = announcements.findById(id).orElseThrow();
            another.executeWithoutResult(other ->
                    service.updateAnnouncement(id, edit("editor", "<p>{{password}}</p>"), false));
            read.setStatus(AnnouncementStatus.PENDING_APPROVAL);
        });

        Announcement now = announcements.findById(id).orElseThrow();
        assertThat(now.getStatus()).isEqualTo(AnnouncementStatus.PENDING_APPROVAL);
        assertThat(now.getCreatedBy()).isEqualTo("editor");
    }

    /** The request read the row for its access check, then another edit was saved, then this one goes on. */
    @Test
    void anEditStartsFromWhatTheEditBeforeItSaved() {
        first.executeWithoutResult(status -> {
            assertThat(announcements.findById(id).orElseThrow().getCreatedBy()).isEqualTo("author");
            another.executeWithoutResult(other ->
                    service.updateAnnouncement(id, edit("admin", "<p>{{password}}</p>"), true));
            service.updateAnnouncement(id, edit("author", "<p>Hello, {{password}}</p>"), false);
        });

        Announcement now = announcements.findById(id).orElseThrow();
        assertThat(now.getCreatedBy()).isEqualTo("author");
        assertThat(texts.findById(now.getRichTextId()).orElseThrow().getContent()).isEqualTo("<p>Hello, {{password}}</p>");
    }
}
