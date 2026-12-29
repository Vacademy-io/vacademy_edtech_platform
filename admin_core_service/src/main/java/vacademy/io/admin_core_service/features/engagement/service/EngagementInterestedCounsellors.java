package vacademy.io.admin_core_service.features.engagement.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import vacademy.io.admin_core_service.features.audience.entity.Audience;
import vacademy.io.admin_core_service.features.audience.service.AutoLeadListProvisioner;
import vacademy.io.admin_core_service.features.counselor_pool.dto.CounselorPoolDTO;
import vacademy.io.admin_core_service.features.counselor_pool.dto.CreatePoolRequest;
import vacademy.io.admin_core_service.features.counselor_pool.entity.CounselorPoolMember;
import vacademy.io.admin_core_service.features.counselor_pool.repository.CounselorPoolMemberRepository;
import vacademy.io.admin_core_service.features.counselor_pool.repository.CounselorPoolRepository;
import vacademy.io.admin_core_service.features.counselor_pool.service.CounselorPoolService;
import vacademy.io.admin_core_service.features.engagement.entity.EngagementEngine;
import vacademy.io.common.exceptions.VacademyException;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;

/**
 * "Give interested leads to: these counsellors" on an engine (the simple form of O1). The admin picks
 * counsellors; the engine keeps its own lead list, "Interested - engine name", fed by a ROUND_ROBIN pool
 * of exactly those people, and points {@code channels.interestedListId} at it. Everything that already
 * works on a hand-over list (the move, the pool assignment, the AI staying quiet, the contact-within
 * watch, the alerts) works unchanged, so the counsellors take interested leads in turn.
 *
 * <p>The list is found again by the engine's id (kept in the list's setting_json), so a renamed engine or
 * list never makes a second one. The pool is found through the list. Picking no counsellors changes
 * nothing here: the channels say what the admin chose (a list of their own, or nobody).
 */
@Service
@Slf4j
public class EngagementInterestedCounsellors {

    /** Root key of the engine's channels JSON: the counsellors interested leads go to, in turn. */
    public static final String SETTING = "interestedCounsellorIds";

    /** Campaign type of the engine's own interested-leads list. */
    static final String LIST_TYPE = "Engine Interested Leads";

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired(required = false)
    @Lazy
    private AutoLeadListProvisioner lists;

    @Autowired(required = false)
    @Lazy
    private CounselorPoolService pools;

    @Autowired(required = false)
    @Lazy
    private CounselorPoolMemberRepository poolMembers;

    @Autowired(required = false)
    @Lazy
    private CounselorPoolRepository poolRepository;

    /** The counsellors picked in these channels, in the order picked; empty when none. */
    public static List<String> ids(String channelsJson) {
        List<String> out = new ArrayList<>();
        if (channelsJson == null || channelsJson.isBlank()) return out;
        try {
            JsonNode arr = JSON.readTree(channelsJson).path(SETTING);
            if (!arr.isArray()) return out;
            LinkedHashSet<String> seen = new LinkedHashSet<>();
            for (JsonNode n : arr) {
                if (n.isTextual() && !n.asText().isBlank()) seen.add(n.asText().trim());
            }
            out.addAll(seen);
        } catch (Exception e) {
            return out;
        }
        return out;
    }

    /**
     * When counsellors are picked: makes sure the engine's list and its round-robin pool exist with exactly
     * those people, and returns the channels with {@code interestedListId} pointing at the list. Otherwise
     * returns the channels as they are. The caller has checked that the people are the institute's staff.
     */
    public String apply(EngagementEngine engine, String channelsJson, String byUserId) {
        List<String> ids = ids(channelsJson);
        if (ids.isEmpty() || engine == null || engine.getId() == null) return channelsJson;
        if (lists == null || pools == null || poolMembers == null || poolRepository == null) {
            throw new VacademyException("Counsellors can't be set up right now. Try again in a moment.");
        }
        ObjectNode root;
        try {
            root = (ObjectNode) JSON.readTree(channelsJson);
        } catch (Exception e) {
            return channelsJson;
        }
        String name = "Interested - " + (engine.getName() == null ? "engine" : engine.getName().trim());
        Audience list = lists.getOrCreateNamed(engine.getInstituteId(), LIST_TYPE, engine.getId(), name,
                "Leads who showed interest to the engagement engine \"" + engine.getName()
                        + "\". The engine gives them to its counsellors in turn.");
        if (list == null) throw new VacademyException("The list for interested leads could not be created");
        if (!"ACTIVE".equalsIgnoreCase(list.getStatus())) {
            throw new VacademyException("The list \"" + list.getCampaignName() + "\" that holds this engine's"
                    + " interested leads is " + String.valueOf(list.getStatus()).toLowerCase()
                    + ". Make it active again in Lead lists, or hand interested leads to a list instead.");
        }
        syncPool(engine, list, ids, byUserId);
        ArrayNode arr = root.putArray(SETTING);
        ids.forEach(arr::add);
        root.put(EngagementInterestHandover.SETTING, list.getId());
        return root.toString();
    }

    /** The list's pool holds exactly these counsellors, in this order for a new pool. */
    private void syncPool(EngagementEngine engine, Audience list, List<String> ids, String byUserId) {
        Optional<CounselorPoolDTO> existing = pools.findPoolForAudience(list.getId());
        if (existing.isEmpty()) {
            createPool(engine, list, ids, byUserId);
            return;
        }
        String poolId = existing.get().getId();
        List<String> current = new ArrayList<>();
        for (CounselorPoolMember m : poolMembers.findByPoolIdAndAudienceIdOrderByDisplayOrderAsc(poolId, list.getId())) {
            if (!current.contains(m.getCounselorUserId())) current.add(m.getCounselorUserId());
        }
        List<String> toAdd = ids.stream().filter(id -> !current.contains(id)).toList();
        if (!toAdd.isEmpty()) pools.addCounselorsToPool(poolId, toAdd, byUserId);
        for (String gone : current) {
            if (!ids.contains(gone)) pools.removeCounselorFromPool(poolId, gone);
        }
    }

    private void createPool(EngagementEngine engine, Audience list, List<String> ids, String byUserId) {
        // Pool names are unique per institute (two engines may share a name): the name is picked before
        // creating, because a failed create would mark the engine's save for rollback.
        String name = list.getCampaignName();
        if (poolRepository.existsByInstituteIdAndNameIgnoreCase(engine.getInstituteId(), name)) {
            name = name + " (" + engine.getId().substring(0, Math.min(8, engine.getId().length())) + ")";
        }
        CreatePoolRequest req = CreatePoolRequest.builder()
                .instituteId(engine.getInstituteId())
                .name(name)
                .description("Interested leads of the engagement engine \"" + engine.getName() + "\", in turn.")
                .assignmentMode("ROUND_ROBIN")
                .audienceIds(List.of(list.getId()))
                .counselorUserIds(ids)
                .build();
        pools.createPool(req, byUserId);
        log.info("Engine {}: interested leads go to {} counsellor(s) in turn, list {}", engine.getId(), ids.size(),
                list.getId());
    }
}
