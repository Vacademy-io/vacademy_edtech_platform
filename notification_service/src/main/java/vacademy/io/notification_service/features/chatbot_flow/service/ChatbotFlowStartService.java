package vacademy.io.notification_service.features.chatbot_flow.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import vacademy.io.notification_service.features.chatbot_flow.dto.FlowStartRequest;
import vacademy.io.notification_service.features.chatbot_flow.dto.FlowStartResult;
import vacademy.io.notification_service.features.chatbot_flow.dto.FlowStartResult.Status;
import vacademy.io.notification_service.features.chatbot_flow.engine.ChatbotFlowEngine;
import vacademy.io.notification_service.features.chatbot_flow.entity.ChatbotFlow;
import vacademy.io.notification_service.features.chatbot_flow.entity.ChatbotFlowEdge;
import vacademy.io.notification_service.features.chatbot_flow.entity.ChatbotFlowNode;
import vacademy.io.notification_service.features.chatbot_flow.entity.ChatbotFlowSession;
import vacademy.io.notification_service.features.chatbot_flow.enums.ChatbotFlowStatus;
import vacademy.io.notification_service.features.chatbot_flow.enums.ChatbotNodeType;
import vacademy.io.notification_service.features.chatbot_flow.enums.ChatbotSessionStatus;
import vacademy.io.notification_service.features.chatbot_flow.repository.ChatbotDelayTaskRepository;
import vacademy.io.notification_service.features.chatbot_flow.repository.ChatbotFlowEdgeRepository;
import vacademy.io.notification_service.features.chatbot_flow.repository.ChatbotFlowNodeRepository;
import vacademy.io.notification_service.features.chatbot_flow.repository.ChatbotFlowRepository;
import vacademy.io.notification_service.features.chatbot_flow.repository.ChatbotFlowSessionRepository;
import vacademy.io.notification_service.features.combot.entity.ChannelToInstituteMapping;
import vacademy.io.notification_service.features.combot.repository.ChannelToInstituteMappingRepository;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Starts a chatbot flow from our side: an outside system (Zoho CRM) has a new lead and wants the
 * institute's flow to open the conversation.
 *
 * <p>WhatsApp only lets a business open a conversation with an approved template, so a flow can be
 * started this way only when its first step is SEND_TEMPLATE. The engine then waits for the person
 * to reply before any step that needs an open conversation (AI reply, question, plain message).
 *
 * <p>Not transactional: it sends a WhatsApp message, like the rest of the engine.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class ChatbotFlowStartService {

    /** Conversations never time out on their own, so one nobody has touched for this long is over. */
    static final Duration ABANDONED_AFTER = Duration.ofHours(24);
    private static final int MAX_VARIABLES = 50;
    private static final int MAX_VALUE = 1000;

    private final ChatbotFlowRepository flowRepository;
    private final ChatbotFlowNodeRepository nodeRepository;
    private final ChatbotFlowEdgeRepository edgeRepository;
    private final ChatbotFlowSessionRepository sessionRepository;
    private final ChatbotDelayTaskRepository delayTaskRepository;
    private final ChannelToInstituteMappingRepository channelRepository;
    private final WhatsAppOptOutStore optOuts;
    private final ChatbotFlowEngine engine;
    private final ObjectMapper objectMapper;

    /** The institute's live flows that begin with a template, for a "start this flow" picker. */
    public List<Map<String, String>> startable(String instituteId) {
        return flowRepository.findByInstituteIdOrderByUpdatedAtDesc(instituteId).stream()
                .filter(f -> ChatbotFlowStatus.ACTIVE.name().equals(f.getStatus()))
                .filter(f -> opening(f.getId()).isPresent())
                .map(f -> Map.of("id", f.getId(), "name", f.getName() == null ? "" : f.getName()))
                .toList();
    }

    public FlowStartResult start(FlowStartRequest r) {
        String phone = r.phone() == null ? "" : r.phone().replaceAll("[^0-9]", "");
        if (blank(r.instituteId()) || blank(r.flowId()) || blank(r.source()) || blank(r.externalRef())) {
            throw bad("instituteId, flowId, source and externalRef are required.");
        }
        if (r.source().length() > 40 || r.externalRef().length() > 191) throw bad("source or externalRef is too long.");
        if (phone.startsWith("0") || phone.length() < 8 || phone.length() > 15) {
            throw bad("The phone number needs its country code.");
        }
        ChatbotFlow flow = flowRepository.findById(r.flowId())
                .filter(f -> r.instituteId().equals(f.getInstituteId()))
                .orElseThrow(() -> bad("This chatbot flow does not exist."));
        if (!ChatbotFlowStatus.ACTIVE.name().equals(flow.getStatus())) throw bad("This chatbot flow is not switched on.");
        ChatbotFlowNode opening = opening(flow.getId())
                .orElseThrow(() -> bad("The flow must begin with an approved WhatsApp template."));
        ChannelToInstituteMapping channel = channelRepository.findAllByInstituteId(r.instituteId()).stream()
                .filter(ChannelToInstituteMapping::isActive).findFirst()
                .orElseThrow(() -> bad("No WhatsApp number is connected."));

        Optional<ChatbotFlowSession> before = sessionRepository.findByInstituteIdAndExternalRef(r.instituteId(), r.externalRef());
        if (before.isPresent()) return repeated(before.get());
        if (optOuts.isOptedOut(r.instituteId(), phone)) {
            return new FlowStartResult(Status.OPTED_OUT, null, "This person asked not to get WhatsApp messages.");
        }
        Optional<ChatbotFlowSession> open = sessionRepository
                .findFirstByInstituteIdAndUserPhoneAndStatusOrderByLastActivityAtDesc(
                        r.instituteId(), phone, ChatbotSessionStatus.ACTIVE.name());
        if (open.isPresent()) {
            if (!abandoned(open.get())) {
                return new FlowStartResult(Status.BUSY, null, "This person is in the middle of another WhatsApp chat.");
            }
            open.get().setStatus(ChatbotSessionStatus.TIMED_OUT.name());
            open.get().setCompletedAt(Timestamp.from(Instant.now()));
            sessionRepository.save(open.get());
        }

        ChatbotFlowSession session;
        try {
            session = sessionRepository.saveAndFlush(ChatbotFlowSession.builder()
                    .flowId(flow.getId()).instituteId(r.instituteId()).userPhone(phone)
                    .channelType(channel.getChannelType()).businessChannelId(channel.getChannelId())
                    .currentNodeId(opening.getId()).status(ChatbotSessionStatus.ACTIVE.name())
                    .context(write(variables(r))).source(r.source()).externalRef(r.externalRef())
                    .lastActivityAt(Timestamp.from(Instant.now())).build());
        } catch (DataIntegrityViolationException e) {
            // The same start arrived twice at once; the other one owns it.
            return sessionRepository.findByInstituteIdAndExternalRef(r.instituteId(), r.externalRef())
                    .map(this::repeated).orElseThrow(() -> e);
        }
        String error = engine.startOutbound(session, opening);
        return error == null
                ? new FlowStartResult(Status.STARTED, session.getId(), null)
                : new FlowStartResult(Status.SEND_FAILED, session.getId(), error);
    }

    private FlowStartResult repeated(ChatbotFlowSession s) {
        return ChatbotSessionStatus.ERROR.name().equals(s.getStatus())
                ? new FlowStartResult(Status.SEND_FAILED, s.getId(), "WhatsApp refused the opening message.")
                : new FlowStartResult(Status.ALREADY_STARTED, s.getId(), null);
    }

    /** The template right after the flow's trigger, if that is how the flow begins. */
    private Optional<ChatbotFlowNode> opening(String flowId) {
        for (ChatbotFlowNode trigger : nodeRepository.findByFlowIdAndNodeType(flowId, ChatbotNodeType.TRIGGER.name())) {
            List<ChatbotFlowEdge> edges = edgeRepository.findBySourceNodeIdOrderBySortOrder(trigger.getId());
            if (edges.isEmpty()) continue;
            Optional<ChatbotFlowNode> first = nodeRepository.findById(edges.get(0).getTargetNodeId())
                    .filter(n -> ChatbotNodeType.SEND_TEMPLATE.name().equals(n.getNodeType()));
            if (first.isPresent()) return first;
        }
        return Optional.empty();
    }

    private boolean abandoned(ChatbotFlowSession s) {
        Timestamp last = s.getLastActivityAt();
        return last != null && last.toInstant().isBefore(Instant.now().minus(ABANDONED_AFTER))
                // Quiet on purpose: a DELAY step is still going to send something.
                && !delayTaskRepository.existsBySessionIdAndStatus(s.getId(), "PENDING");
    }

    private Map<String, Object> variables(FlowStartRequest r) {
        Map<String, Object> out = new HashMap<>();
        if (r.variables() != null) {
            if (r.variables().size() > MAX_VARIABLES) throw bad("Too many variables.");
            r.variables().forEach((k, v) -> {
                // "__" and "lead_" keys are the engine's own state.
                if (blank(k) || v == null || k.startsWith("__") || k.startsWith("lead_")) return;
                out.put(k, v.length() > MAX_VALUE ? v.substring(0, MAX_VALUE) : v);
            });
        }
        if (!blank(r.name())) out.put("name", r.name());
        return out;
    }

    private String write(Map<String, Object> m) {
        try {
            return objectMapper.writeValueAsString(m);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
