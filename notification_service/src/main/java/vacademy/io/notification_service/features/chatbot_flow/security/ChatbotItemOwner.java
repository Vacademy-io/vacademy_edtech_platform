package vacademy.io.notification_service.features.chatbot_flow.security;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vacademy.io.notification_service.features.chatbot_flow.entity.ChatbotEscalation;
import vacademy.io.notification_service.features.chatbot_flow.entity.ChatbotFlow;
import vacademy.io.notification_service.features.chatbot_flow.entity.ChatbotFlowSession;
import vacademy.io.notification_service.features.chatbot_flow.entity.NotificationTemplate;
import vacademy.io.notification_service.features.chatbot_flow.entity.WhatsAppTemplate;
import vacademy.io.notification_service.features.chatbot_flow.repository.ChatbotEscalationRepository;
import vacademy.io.notification_service.features.chatbot_flow.repository.ChatbotFlowRepository;
import vacademy.io.notification_service.features.chatbot_flow.repository.ChatbotFlowSessionRepository;
import vacademy.io.notification_service.features.chatbot_flow.repository.NotificationTemplateRepository;
import vacademy.io.notification_service.features.chatbot_flow.repository.WhatsAppTemplateRepository;

/**
 * The institute an item addressed by id belongs to, or null when there is no such item (the
 * handler then answers as it always has, usually 404).
 */
@Component
@RequiredArgsConstructor
public class ChatbotItemOwner {

    private final ChatbotFlowRepository flowRepository;
    private final ChatbotFlowSessionRepository sessionRepository;
    private final NotificationTemplateRepository templateRepository;
    private final WhatsAppTemplateRepository whatsAppTemplateRepository;
    private final ChatbotEscalationRepository escalationRepository;

    public String flow(String flowId) {
        return flowId == null ? null : flowRepository.findById(flowId).map(ChatbotFlow::getInstituteId).orElse(null);
    }

    public String session(String sessionId) {
        if (sessionId == null) {
            return null;
        }
        ChatbotFlowSession session = sessionRepository.findById(sessionId).orElse(null);
        if (session == null) {
            return null;
        }
        return session.getInstituteId() != null ? session.getInstituteId() : flow(session.getFlowId());
    }

    public String template(String id) {
        return id == null ? null : templateRepository.findById(id).map(NotificationTemplate::getInstituteId).orElse(null);
    }

    public String whatsAppTemplate(String id) {
        return id == null ? null
                : whatsAppTemplateRepository.findById(id).map(WhatsAppTemplate::getInstituteId).orElse(null);
    }

    public String escalation(String id) {
        return id == null ? null
                : escalationRepository.findById(id).map(ChatbotEscalation::getInstituteId).orElse(null);
    }
}
