package vacademy.io.admin_core_service.features.zoho_crm;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.common.auth.model.CustomUserDetails;

import java.util.List;
import java.util.Map;

/** Settings → AI calling → Zoho CRM. Institute admins only; the callback is the one public route. */
@RestController
@RequestMapping("/admin-core-service")
@RequiredArgsConstructor
public class ZohoCrmController {

    private static final String BASE = "/v1/zoho-crm";

    private final ZohoCrmConnectService service;
    private final InstituteAccessValidator validator;

    @GetMapping(BASE)
    public Map<String, Object> view(@RequestParam String instituteId, @RequestAttribute("user") CustomUserDetails user) {
        validator.requireInstituteAdmin(user, instituteId);
        return service.view(instituteId);
    }

    @PostMapping(BASE + "/connect")
    public Map<String, Object> connect(@RequestParam String instituteId, @RequestParam(required = false) String origin,
                                       @RequestAttribute("user") CustomUserDetails user) {
        validator.requireInstituteAdmin(user, instituteId);
        return Map.of("url", service.start(instituteId, user.getUserId(), origin));
    }

    @PostMapping(BASE + "/complete")
    public Map<String, Object> complete(@RequestParam String instituteId, @RequestBody CompleteBody body,
                                        @RequestAttribute("user") CustomUserDetails user) {
        validator.requireInstituteAdmin(user, instituteId);
        return service.complete(instituteId, user.getUserId(), body.session(), body.proof());
    }

    @PutMapping(BASE + "/settings")
    public Map<String, Object> save(@RequestParam String instituteId, @RequestBody SettingsBody b,
                                    @RequestAttribute("user") CustomUserDetails user) {
        validator.requireInstituteAdmin(user, instituteId);
        return service.save(instituteId, new ZohoCrmStore.Settings(b.module(), b.agentId(), b.countryCode(),
                b.autoCall(), b.testMode(), b.dailyLimit(), b.createTasks(),
                b.variableMap() == null ? Map.of() : b.variableMap(), b.statusMap() == null ? Map.of() : b.statusMap(),
                b.newLeadFlow(), b.resultFlows() == null ? Map.of() : b.resultFlows(),
                b.answerMap() == null ? Map.of() : b.answerMap()));
    }

    @GetMapping(BASE + "/fields")
    public List<Map<String, Object>> fields(@RequestParam String instituteId, @RequestParam String module,
                                            @RequestAttribute("user") CustomUserDetails user) {
        validator.requireInstituteAdmin(user, instituteId);
        return service.fields(instituteId, module);
    }

    /** Chatbot flows that can be started for a Zoho record, with the questions each asks. */
    @GetMapping(BASE + "/whatsapp-flows")
    public JsonNode whatsappFlows(@RequestParam String instituteId, @RequestAttribute("user") CustomUserDetails user) {
        validator.requireInstituteAdmin(user, instituteId);
        return service.whatsappFlows(instituteId);
    }

    @DeleteMapping(BASE)
    public Map<String, Object> disconnect(@RequestParam String instituteId,
                                          @RequestAttribute("user") CustomUserDetails user) {
        validator.requireInstituteAdmin(user, instituteId);
        service.disconnect(instituteId);
        return Map.of("disconnected", true);
    }

    /** Where Zoho returns the browser. Public (/open/**), so everything in it is checked. */
    @GetMapping("/open/zoho-crm/oauth/callback")
    public ResponseEntity<Void> callback(@RequestParam(required = false) String code,
                                         @RequestParam(required = false) String state,
                                         @RequestParam(required = false) String error,
                                         @RequestParam(value = "accounts-server", required = false) String accountsServer) {
        return ResponseEntity.status(HttpStatus.FOUND).cacheControl(CacheControl.noStore())
                .header(HttpHeaders.LOCATION, service.callback(code, state, accountsServer, error)).build();
    }

    public record CompleteBody(String session, String proof) {
    }

    public record SettingsBody(String module, @JsonProperty("agent_id") String agentId,
                               @JsonProperty("country_code") String countryCode,
                               @JsonProperty("auto_call") boolean autoCall, @JsonProperty("test_mode") boolean testMode,
                               @JsonProperty("daily_limit") int dailyLimit,
                               @JsonProperty("create_tasks") boolean createTasks,
                               @JsonProperty("variable_map") Map<String, String> variableMap,
                               @JsonProperty("status_map") Map<String, String> statusMap,
                               @JsonProperty("wa_new_lead_flow") String newLeadFlow,
                               @JsonProperty("wa_result_flows") Map<String, String> resultFlows,
                               @JsonProperty("wa_answer_map") Map<String, String> answerMap) {
    }
}
