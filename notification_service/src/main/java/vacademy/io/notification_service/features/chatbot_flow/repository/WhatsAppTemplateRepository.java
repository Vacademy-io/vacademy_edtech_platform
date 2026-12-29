package vacademy.io.notification_service.features.chatbot_flow.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vacademy.io.notification_service.features.chatbot_flow.entity.WhatsAppTemplate;

import java.util.List;
import java.util.Optional;

@Repository
public interface WhatsAppTemplateRepository extends JpaRepository<WhatsAppTemplate, String> {

    List<WhatsAppTemplate> findByInstituteIdOrderByUpdatedAtDesc(String instituteId);

    List<WhatsAppTemplate> findByInstituteIdAndStatusOrderByUpdatedAtDesc(String instituteId, String status);

    /** The default number's copy: a template on a further number has its own row. */
    @Query("SELECT t FROM WhatsAppTemplate t WHERE t.instituteId = :instituteId AND t.name = :name"
            + " AND t.language = :language AND t.senderChannelId IS NULL")
    Optional<WhatsAppTemplate> findByInstituteIdAndNameAndLanguage(@Param("instituteId") String instituteId,
            @Param("name") String name, @Param("language") String language);

    /** The copy held by one further number. */
    Optional<WhatsAppTemplate> findFirstByInstituteIdAndNameAndLanguageAndSenderChannelId(
            String instituteId, String name, String language, String senderChannelId);

    /** The copy on a number: a further number by its channel id, the default number for null. */
    default Optional<WhatsAppTemplate> findForSender(String instituteId, String name, String language,
            String senderChannelId) {
        return senderChannelId == null || senderChannelId.isBlank()
                ? findByInstituteIdAndNameAndLanguage(instituteId, name, language)
                : findFirstByInstituteIdAndNameAndLanguageAndSenderChannelId(instituteId, name, language,
                        senderChannelId.trim());
    }

    List<WhatsAppTemplate> findByInstituteIdAndNameContainingIgnoreCaseOrInstituteIdAndBodyTextContainingIgnoreCase(
            String instituteId1, String name, String instituteId2, String bodyText);
}
