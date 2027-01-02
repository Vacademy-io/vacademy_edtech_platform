package vacademy.io.notification_service.features.chatbot_flow.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vacademy.io.notification_service.features.chatbot_flow.entity.NotificationTemplate;

import java.util.List;
import java.util.Optional;

@Repository
public interface NotificationTemplateRepository extends JpaRepository<NotificationTemplate, String> {

    List<NotificationTemplate> findByInstituteIdOrderByUpdatedAtDesc(String instituteId);

    List<NotificationTemplate> findByInstituteIdAndStatusOrderByUpdatedAtDesc(String instituteId, String status);

    List<NotificationTemplate> findByInstituteIdAndName(String instituteId, String name);

    /** The default number's copy: a template on a further number has its own row. */
    @Query("SELECT t FROM NotificationTemplate t WHERE t.instituteId = :instituteId AND t.name = :name"
            + " AND t.language = :language AND t.senderChannelId IS NULL")
    Optional<NotificationTemplate> findByInstituteIdAndNameAndLanguage(@Param("instituteId") String instituteId,
            @Param("name") String name, @Param("language") String language);

    /** The copy held by one further number. */
    Optional<NotificationTemplate> findFirstByInstituteIdAndNameAndLanguageAndSenderChannelId(
            String instituteId, String name, String language, String senderChannelId);

    List<NotificationTemplate> findByInstituteIdAndNameContainingIgnoreCaseOrInstituteIdAndBodyTextContainingIgnoreCase(
            String instituteId1, String name, String instituteId2, String bodyText);

    // New: filter by channel type
    List<NotificationTemplate> findByInstituteIdAndChannelTypeOrderByUpdatedAtDesc(String instituteId, String channelType);

    /** The default number's copy, as above; email templates have no number. */
    @Query("SELECT t FROM NotificationTemplate t WHERE t.instituteId = :instituteId AND t.name = :name"
            + " AND t.channelType = :channelType AND t.senderChannelId IS NULL")
    Optional<NotificationTemplate> findByInstituteIdAndNameAndChannelType(@Param("instituteId") String instituteId,
            @Param("name") String name, @Param("channelType") String channelType);
}
