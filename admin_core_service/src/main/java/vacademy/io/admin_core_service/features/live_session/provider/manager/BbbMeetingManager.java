package vacademy.io.admin_core_service.features.live_session.provider.manager;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import vacademy.io.admin_core_service.features.institute.repository.InstituteRepository;
import vacademy.io.admin_core_service.features.live_session.provider.LiveSessionProviderStrategy;
import vacademy.io.admin_core_service.features.live_session.provider.entity.BbbServerPool;
import vacademy.io.admin_core_service.features.live_session.provider.entity.LiveSessionProviderConfig;
import vacademy.io.admin_core_service.features.live_session.provider.dto.ProviderConnectRequestDTO;
import vacademy.io.admin_core_service.features.live_session.provider.repository.LiveSessionProviderConfigRepository;
import vacademy.io.admin_core_service.features.live_session.provider.service.BbbActivenessTokenService;
import vacademy.io.admin_core_service.features.live_session.provider.service.BbbAiClassTokenService;
import vacademy.io.admin_core_service.features.live_session.provider.service.BbbCameraBackgroundService;
import vacademy.io.admin_core_service.features.live_session.provider.service.BbbMediaUploadTokenService;
import vacademy.io.admin_core_service.features.live_session.provider.service.BbbServerRouter;
import vacademy.io.admin_core_service.features.media_service.service.MediaService;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.institute.entity.Institute;
import vacademy.io.common.meeting.dto.*;
import vacademy.io.common.meeting.enums.MeetingProvider;

import javax.xml.parsers.DocumentBuilderFactory;
import vacademy.io.admin_core_service.features.institute_pulse.dto.BbbRunningMeetingDTO;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import vacademy.io.admin_core_service.features.student_analysis.service.aggregation.ThemeColorResolver;

/**
 * BigBlueButton implementation of LiveSessionProviderStrategy.
 *
 * BBB uses a REST API with SHA-256 checksum authentication.
 * API reference: https://docs.bigbluebutton.org/development/api/
 *
 * Multi-server support: When a BbbServerRouter is available, meeting creation
 * uses sequential-fill routing across the server pool. Join/recording/attendance
 * operations resolve the server from the schedule's bbbServerId field.
 *
 * Config stored in configJson (legacy, per-institute):
 * {
 * "apiUrl": "https://meet.vacademy.io/bigbluebutton/api",
 * "secret": "shared-secret-here"
 * }
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class BbbMeetingManager implements LiveSessionProviderStrategy {

    private final ObjectMapper objectMapper;
    private final LiveSessionProviderConfigRepository configRepository;
    private final WebClient.Builder webClientBuilder;
    private final InstituteRepository instituteRepository;
    private final MediaService mediaService;
    private final BbbServerRouter serverRouter;
    private final BbbActivenessTokenService activenessTokenService;
    private final BbbMediaUploadTokenService mediaUploadTokenService;
    private final BbbCameraBackgroundService cameraBackgroundService;

    @Value("${tool.executor.base-url:http://localhost}")
    private String backendBaseUrl;

    /** Public URL reachable from the BBB server (for callbacks). */
    @Value("${bbb.callback.base-url:${tool.executor.base-url:http://localhost}}")
    private String bbbCallbackBaseUrl;

    /**
     * Kill-switch for the self-hosted Picture-in-Picture HTML5 plugin (webcams +
     * screen-share in a floating window). Default on; set bbb.plugins.pip.enabled=false
     * to disable platform-wide without a redeploy. Both bundles are hosted on each BBB
     * server: https://<host>/plugins/picture-in-picture/ (BBB stock, installed by hand)
     * and https://<host>/plugins/vacademy-pip/ (built from
     * bigbluebutton-server/plugins-src/vacademy-pip, installed by install-recording-hook.sh).
     */
    @Value("${bbb.plugins.pip.enabled:true}")
    private boolean pipPluginEnabled;

    /**
     * Kill-switch for the opt-in camera activeness plugin (per-session setting
     * bbb_config.activeness_score). Hosted alongside PiP at
     * https://<host>/plugins/vacademy-activeness/manifest.json. Set
     * bbb.plugins.activeness.enabled=false to stop loading it platform-wide.
     */
    @Value("${bbb.plugins.activeness.enabled:true}")
    private boolean activenessPluginEnabled;

    /**
     * Kill-switch for the institute camera background (Settings -> Live Class). Only institutes
     * that uploaded an image are affected either way; false stops it platform-wide for classes
     * started afterwards.
     */
    @Value("${bbb.plugins.camera-background.enabled:true}")
    private boolean cameraBackgroundEnabled;

    /**
     * Lets a meeting run inside a frame on another site (the learner app on
     * Android/iOS/desktop, white-label learner domains). bbb-web otherwise requires
     * its JSESSIONID cookie on audio/video/chat/slides requests, and browsers drop
     * that cookie (no SameSite=None) when the class sits in a cross-site frame, so
     * the join fails. With this on, the client's sessionToken alone authorises those
     * requests. Trade-off: a leaked /html5client/?sessionToken= link then works on
     * any device until the class ends (without it, the link is useless outside the
     * learner's own browser), so it is OFF by default and enabled per institute.
     * Comma-separated institute ids, or "*" for all; empty = off. Applies only to
     * meetings created after it is set (needs an admin_core restart to change). The
     * meeting is tagged meta_vacademy-inapp=1 so the join path can tell
     * frame-capable meetings from older ones. NOTE: BBB does not copy this flag to
     * breakout rooms (it does copy meta_*), so never trust the tag for breakouts.
     */
    @Value("${bbb.inapp.institute-ids:}")
    private String inAppInstituteIds;

    /**
     * Which learner-app clients may show a class in-app (comma list of
     * web, android, ios, electron). Only "web" by default: Android needs a native
     * release first (keep-awake, lock-screen audio, PiP), iOS/desktop follow after
     * device tests. See resolveOpenMode.
     */
    @Value("${bbb.inapp.clients:web}")
    private String inAppClients;

    /**
     * Kill-switch for the AI teacher inside a meeting (per-session setting bbb_config.ai_class; plugin at
     * https://<host>/plugins/vacademy-ai-class/manifest.json). The same property stops the join tickets
     * (see BbbAiClassTokenService).
     */
    @Value("${bbb.plugins.ai-class.enabled:true}")
    private boolean aiClassPluginEnabled;

    boolean isInAppEnabled(String instituteId) {
        if (inAppInstituteIds == null || inAppInstituteIds.isBlank()) return false;
        for (String id : inAppInstituteIds.split(",")) {
            String t = id.trim();
            if (t.equals("*") || (instituteId != null && t.equals(instituteId))) return true;
        }
        return false;
    }

    /** Where the activeness plugin POSTs its per-learner report (no JWT; HMAC token in the body). */
    private static final String ACTIVENESS_REPORT_PATH =
            "/admin-core-service/live-sessions/provider/meeting/bbb-activeness";

    /** Base path the media upload plugin calls (/init, /complete; no JWT, HMAC token in the body). */
    private static final String MEDIA_UPLOAD_PATH =
            "/admin-core-service/live-sessions/provider/meeting/bbb-media";

    /** Where BBB fetches an institute's client-settings override (public, no JWT). */
    private static final String CLIENT_SETTINGS_PATH =
            "/admin-core-service/live-sessions/provider/meeting/bbb-client-settings";

    private static final List<String> ACTIVE = List.of("ACTIVE");

    /** Admin portal page a presenter returns to after a class, and the query parameter that opens its feedback form. */
    static final String HOST_EXIT_PATH = "/study-library/live-session";
    static final String HOST_FEEDBACK_PARAM = "classFeedback";

    /**
     * Admin app a presenter returns to when their institute has no admin or teacher portal URL of its own
     * but runs on a Vacademy-hosted learner portal (the usual shared-admin set-up). Without it such a
     * presenter kept the meeting's learner feedback exit.
     */
    @Value("${bbb.host-exit.default-admin-url:https://dash.vacademy.io}")
    private String defaultHostExitBase = "https://dash.vacademy.io";

    /** Base domain of the Vacademy-hosted portals; only an institute whose learner portal sits on it gets the default above. */
    @Value("${vacademy.base.domain:vacademy.io}")
    private String vacademyBaseDomain = "vacademy.io";

    @Override
    public String getProviderName() {
        return MeetingProvider.BBB_MEETING.name();
    }

    // -----------------------------------------------------------------------
    // Connect (store API URL + secret)
    // -----------------------------------------------------------------------

    @Override
    public LiveSessionProviderConfig connectProvider(ProviderConnectRequestDTO request) {
        String provider = MeetingProvider.BBB_MEETING.name();

        // For BBB, clientId = apiUrl, clientSecret = shared secret
        Map<String, Object> configMap = new HashMap<>();
        configMap.put("apiUrl", request.getClientId());
        configMap.put("secret", request.getClientSecret());

        String configJson;
        try {
            configJson = objectMapper.writeValueAsString(configMap);
        } catch (Exception e) {
            throw new VacademyException("Failed to serialize BBB config");
        }

        // BBB is Vacademy-level (instituteId can be null)
        Optional<LiveSessionProviderConfig> existing = request.getInstituteId() != null
                ? configRepository.findByInstituteIdAndProviderAndStatusIn(request.getInstituteId(), provider, ACTIVE)
                : configRepository.findByProviderAndStatusIn(provider, ACTIVE);

        LiveSessionProviderConfig config;
        if (existing.isPresent()) {
            config = existing.get();
            config.setConfigJson(configJson);
            config.setUpdatedAt(new Date());
        } else {
            config = LiveSessionProviderConfig.builder()
                    .instituteId(request.getInstituteId())
                    .provider(provider)
                    .configJson(configJson)
                    .status("ACTIVE")
                    .build();
        }

        return configRepository.save(config);
    }

    @Override
    public ParticipantJoinLinkDTO getParticipantJoinLink(String providerMeetingId, String participantName,
            String participantEmail, String instituteId) {
        String joinUrl = buildJoinUrlForUser(providerMeetingId, participantName, participantEmail, "VIEWER",
                instituteId);
        return ParticipantJoinLinkDTO.builder()
                .joinLink(joinUrl)
                .participantName(participantName)
                .participantEmail(participantEmail)
                .providerMeetingId(providerMeetingId)
                .build();
    }

    // -----------------------------------------------------------------------
    // Create meeting
    // -----------------------------------------------------------------------

    @Override
    public CreateMeetingResponseDTO createMeeting(CreateMeetingRequestDTO request, String instituteId) {
        // Use server pool router for meeting placement
        BbbServerPool selectedServer = null;
        String apiUrl;
        String secret;

        try {
            selectedServer = serverRouter.pickServer();
            apiUrl = selectedServer.getApiUrl();
            secret = selectedServer.getSecret();
            log.info("[BBB] Routed meeting to server: {} ({})", selectedServer.getSlug(), selectedServer.getDomain());
        } catch (Exception e) {
            // Fallback to legacy config if router fails (e.g., empty pool table)
            log.warn("[BBB] Server pool routing failed, falling back to legacy config: {}", e.getMessage());
            Map<String, Object> cfg = getConfigMap(instituteId);
            apiUrl = (String) cfg.get("apiUrl");
            secret = (String) cfg.get("secret");
        }

        String meetingId = UUID.randomUUID().toString();

        // Fetch institute branding
        String instituteName = "Live Class";
        String themeColor = null;
        String logoUrl = null;
        String learnerBaseUrl = null;
        String instituteSettingJson = null;
        if (instituteId != null) {
            try {
                Institute institute = instituteRepository.findById(instituteId).orElse(null);
                if (institute != null) {
                    instituteSettingJson = institute.getSetting();
                    if (institute.getInstituteName() != null && !institute.getInstituteName().isBlank()) {
                        instituteName = institute.getInstituteName();
                    }
                    // A preset NAME ("primary", "blue", ...) is not a colour BBB can paint;
                    // unresolvable codes leave BBB's default banner colour.
                    String resolved = ThemeColorResolver.resolve(institute.getInstituteThemeCode());
                    if (resolved != null) {
                        themeColor = bbbBrandColor(resolved);
                    }
                    if (institute.getLogoFileId() != null && !institute.getLogoFileId().isBlank()) {
                        logoUrl = mediaService.getFilePublicUrlByIdWithoutExpiry(institute.getLogoFileId());
                    }
                    if (institute.getLearnerPortalBaseUrl() != null && !institute.getLearnerPortalBaseUrl().isBlank()) {
                        learnerBaseUrl = institute.getLearnerPortalBaseUrl();
                        if (!learnerBaseUrl.startsWith("http")) {
                            learnerBaseUrl = "https://" + learnerBaseUrl;
                        }
                    }
                }
            } catch (Exception e) {
                log.warn("[BBB] Failed to fetch institute branding for {}: {}", instituteId, e.getMessage());
            }
        }

        // Read BBB config from request (admin-set options). resolveProviderConfig()
        // prefers the generic providerConfig and falls back to the legacy bbbConfig.
        // Keys are snake_case because BbbConfigDTO uses @JsonNaming(SnakeCaseStrategy)
        Map<String, Object> bbbCfg = request.resolveProviderConfig() != null ? request.resolveProviderConfig() : Map.of();
        boolean record = boolOrDefault(bbbCfg, "record", true);
        boolean autoStartRec = boolOrDefault(bbbCfg, "auto_start_recording", true);
        boolean muteOnStart = boolOrDefault(bbbCfg, "mute_on_start", true);
        boolean webcamsOnlyForMod = boolOrDefault(bbbCfg, "webcams_only_for_moderator", false);
        String guestPolicy = bbbCfg.containsKey("guest_policy") ? String.valueOf(bbbCfg.get("guest_policy"))
                : "ALWAYS_ACCEPT";
        // Webcam caps protect server CPU/bandwidth on large classes (cameras scale
        // exponentially: 20 cams ≈ 400 streams). Defaults: max 20 simultaneous cameras
        // per meeting, max 3 per user. 0 disables the respective cap. Admin-overridable
        // via the provider config keys below.
        int meetingCameraCap = intOrDefault(bbbCfg, "meeting_camera_cap", 20);
        int userCameraCap = intOrDefault(bbbCfg, "user_camera_cap", 3);
        // Lock settings restrict VIEWERS (students) only — moderators keep full
        // access, e.g. a teacher can still private-message a locked student.
        // disable_mic pins viewers to the listen-only path. Transparent listen-only
        // (forced on per-meeting in buildJoinUrlForUser) already keeps idle students
        // off hot FreeSWITCH channels; the lock turns that from a default into a
        // guarantee — no viewer can take a mic channel, so a large broadcast class
        // can't be hurt by an unmute stampede. disable_cam likewise guarantees the
        // presenter is the only camera producer.
        boolean disableMic = boolOrDefault(bbbCfg, "disable_mic", false);
        boolean disableCam = boolOrDefault(bbbCfg, "disable_cam", false);
        boolean disablePrivateChat = boolOrDefault(bbbCfg, "disable_private_chat", false);
        boolean disablePublicChat = boolOrDefault(bbbCfg, "disable_public_chat", false);
        boolean disableSharedNotes = boolOrDefault(bbbCfg, "disable_shared_notes", false);
        boolean hideUserList = boolOrDefault(bbbCfg, "hide_user_list", false);
        boolean endWhenNoModerator = boolOrDefault(bbbCfg, "end_when_no_moderator", false);
        // The AI teacher in the meeting. When she gives the class, learners never see or hear each other:
        // cameras go to the host only, and they listen (they speak to her in the class screen). As in her
        // classes on our own screen, there is no list of who else is there and no chat between them.
        boolean aiClass = aiClassPluginEnabled && BbbAiClassTokenService.modeOf(bbbCfg) != null;
        boolean aiTeaches = aiClass && BbbAiClassTokenService.aiTeaches(bbbCfg);
        if (aiTeaches) {
            webcamsOnlyForMod = true;
            disableMic = true;
            hideUserList = true;
            disablePrivateChat = true;
            disablePublicChat = true;
        }
        // Opt-in camera attention score. Only loaded when the platform kill-switch is
        // on and a token secret exists — without a secret no learner gets a token, so
        // the plugin would have nowhere to report.
        boolean activenessScore = activenessPluginEnabled
                && boolOrDefault(bbbCfg, "activeness_score", false)
                && activenessTokenService.isConfigured();
        // "Upload video or MP3" in the external video popup, for enabled institutes only.
        boolean mediaUpload = mediaUploadTokenService.isEnabledFor(instituteId);
        // The institute's fixed camera background. BBB fetches the settings file itself, so it
        // needs a public callback address; without one the class simply has no background.
        boolean cameraBackground = cameraBackgroundEnabled && cameraBackgroundNotOptedOut(bbbCfg)
                && !bbbCallbackBaseUrl.contains("localhost")
                && cameraBackgroundService.activeConfig(instituteId).isPresent();

        Map<String, String> params = new LinkedHashMap<>();
        params.put("name", request.getTopic() != null ? request.getTopic() : instituteName + " Live Class");
        params.put("meetingID", meetingId);
        params.put("record", String.valueOf(record));
        params.put("autoStartRecording", String.valueOf(autoStartRec));
        params.put("allowStartStopRecording", "true");
        params.put("muteOnStart", String.valueOf(muteOnStart));
        params.put("webcamsOnlyForModerator", String.valueOf(webcamsOnlyForMod));
        params.put("meetingCameraCap", String.valueOf(meetingCameraCap));
        params.put("userCameraCap", String.valueOf(userCameraCap));
        params.put("guestPolicy", guestPolicy);
        params.put("lockSettingsDisableMic", String.valueOf(disableMic));
        params.put("lockSettingsDisableCam", String.valueOf(disableCam));
        params.put("lockSettingsDisablePrivateChat", String.valueOf(disablePrivateChat));
        params.put("lockSettingsDisablePublicChat", String.valueOf(disablePublicChat));
        params.put("lockSettingsDisableNotes", String.valueOf(disableSharedNotes));
        params.put("lockSettingsHideUserList", String.valueOf(hideUserList));
        // Auto-end after the last moderator leaves — saves server capacity when a
        // teacher forgets to end the class. Delay gives them room to rejoin after
        // a network drop without killing the meeting for everyone.
        if (endWhenNoModerator) {
            params.put("endWhenNoModerator", "true");
            params.put("endWhenNoModeratorDelayInMinutes",
                    String.valueOf(intOrDefault(bbbCfg, "end_when_no_moderator_delay_minutes", 10)));
        }
        params.put("welcome", "");
        Optional<String> layout = BbbMeetingLayout.resolve(bbbCfg.get("default_layout"), instituteSettingJson, objectMapper);
        // Also where a person teaches and she helps: her panel beside the class needs its full height, and she has
        // the main part whenever they call her.
        if (aiClass) {
            layout = Optional.of(BbbMeetingLayout.forAiTeacher(layout));
        }
        layout.ifPresent(chosen -> params.put("meetingLayout", chosen));

        // Institute branding
        if (logoUrl != null) {
            params.put("logo", logoUrl);
        }
        if (themeColor != null) {
            params.put("bannerColor", themeColor);
        }
        params.put("bannerText", instituteName);

        // Whitelabeling: disable default BBB presentation (removes "Welcome to
        // BigBlueButton" slide)
        params.put("preUploadedPresentationOverrideDefault", "true");

        // Whitelabeling: set custom copyright/branding text
        params.put("copyright", "\u00A9 " + instituteName);

        // Whitelabeling: metadata for client-side branding
        params.put("meta_bbb-origin-server-name", instituteName);
        params.put("meta_bbb-origin", instituteName);
        // Lets the BBB health dashboard group classes by institute and serve each
        // institute's read-only status page (bigbluebutton-server/bbb-health-dashboard.py).
        if (instituteId != null && !instituteId.isBlank()) {
            params.put("meta_vacademy-institute-id", instituteId);
        }

        // Redirect students to the feedback page when meeting ends.
        // If feedback is disabled for this session, the page auto-redirects to the listing.
        // In-app meetings add vxBbbExit=1: when the class runs inside the learner app's
        // frame, that page tells the app (index.html) to close the class view instead of
        // loading the whole portal inside the frame. In a normal tab the marker is ignored.
        boolean inAppMeeting = isInAppEnabled(instituteId);
        if (learnerBaseUrl != null && request.getScheduleId() != null) {
            String feedbackUrl = learnerBaseUrl + "/study-library/live-class/feedback?scheduleId=" + request.getScheduleId()
                    + (inAppMeeting ? "&vxBbbExit=1" : "");
            params.put("logoutURL", feedbackUrl);
            params.put("meetingEndedURL", feedbackUrl);
        } else if (learnerBaseUrl != null) {
            String listUrl = learnerBaseUrl + "/study-library/live-class" + (inAppMeeting ? "?vxBbbExit=1" : "");
            params.put("logoutURL", listUrl);
            params.put("meetingEndedURL", listUrl);
        }

        // BBB hard-stops a meeting after `duration` minutes (BBB shows "X minutes left"
        // warnings near the end, then ends it). Add a 30-minute buffer beyond the chosen/
        // scheduled length so a class is never cut short, while still giving BBB a bound
        // so the recording pipeline reliably kicks off.
        if (request.getDurationMinutes() > 0) {
            params.put("duration", String.valueOf(request.getDurationMinutes() + 30));
        }

        // Guard: if bbbCallbackBaseUrl is localhost the BBB server (Hetzner) can never
        // reach it — callbacks will silently fail. Log a loud error so it's caught early.
        if (bbbCallbackBaseUrl.contains("localhost")) {
            log.error("[BBB] CRITICAL: bbb.callback.base-url='{}' — BBB callbacks will FAIL from external server! "
                    + "Set BBB_CALLBACK_BASE_URL or ADMIN_CORE_SERVICE_BASE_URL env var.", bbbCallbackBaseUrl);
        }

        // Set end callback URL so BBB notifies us when the meeting ends.
        // Uses bbbCallbackBaseUrl (public URL) since BBB server is external.
        if (request.getScheduleId() != null) {
            String callbackUrl = bbbCallbackBaseUrl
                    + "/admin-core-service/live-sessions/provider/meeting/bbb-callback?scheduleId="
                    + request.getScheduleId();
            if (secret != null && !secret.isBlank()) {
                callbackUrl += "&sig=" + vacademy.io.admin_core_service.features.live_session.provider.util
                        .ClassEndedSignature.of(request.getScheduleId(), secret);
            }
            params.put("meta_endCallbackUrl", callbackUrl);

            // Analytics callback — BBB POSTs per-attendee duration & engagement data after meeting ends
            String analyticsCallbackUrl = bbbCallbackBaseUrl
                    + "/admin-core-service/live-sessions/provider/meeting/bbb-analytics-callback?scheduleId="
                    + request.getScheduleId();
            params.put("meta_analytics-callback-url", analyticsCallbackUrl);
        }

        // Retain event data so BBB can send analytics callback after meeting ends
        params.put("keepEvents", "true");

        // In-app classes: no session cookie needed inside a cross-site frame (see field doc).
        if (isInAppEnabled(instituteId)) {
            params.put("allowRequestsWithoutSession", "true");
            params.put("meta_vacademy-inapp", "1");
        }

        // HTML5 Picture-in-Picture plugin (webcams + screen-share in a floating window).
        // The bundle is self-hosted on the routed BBB server, so derive the manifest URL
        // from that server's apiUrl (strip "/bigbluebutton/api"). Relative entrypoints in
        // the manifest keep it domain-agnostic across the pool. buildQueryString() URL-encodes
        // the JSON value. Toggle off via bbb.plugins.pip.enabled=false.
        //
        // The activeness plugin (on-device camera attention score) is served from the
        // same /plugins/ tree and joins the same array when the session opted in.
        if (pipPluginEnabled || activenessScore || mediaUpload || cameraBackground || aiClass) {
            // The participant's BROWSER fetches this manifest, so it has to be on the
            // host they are actually on. Built from apiUrl it would always be the
            // canonical domain, which still loads (plugin assets send CORS headers)
            // but shows meet.vacademy.io in an institute's devtools.
            String bbbBaseUrl = applyInstituteLiveSessionDomain(apiUrl, instituteId, selectedServer)
                    .replaceAll("/bigbluebutton/api/?$", "");
            List<String> manifestUrls = new ArrayList<>();
            if (pipPluginEnabled) {
                // The stock plugin uses Document Picture-in-Picture, which only works in a
                // top-level page; in-app classes run in a frame, so they get only Vacademy's PiP
                // (plugins-src/vacademy-pip: composited video PiP, or the Android app's PiP).
                // Everyone else keeps the stock plugin (opens by itself on a Chrome tab switch,
                // with slides and raised hands) and also gets vacademy-pip for its PiP button:
                // the stock one has none, so a teacher sharing the screen who moved to another
                // app got no PiP at all. vacademy-pip registers no automatic PiP, so the two
                // never compete for the tab switch.
                if (!inAppMeeting) {
                    manifestUrls.add(bbbBaseUrl + "/plugins/picture-in-picture/manifest.json");
                }
                manifestUrls.add(bbbBaseUrl + "/plugins/vacademy-pip/manifest.json");
            }
            if (activenessScore) {
                manifestUrls.add(bbbBaseUrl + "/plugins/vacademy-activeness/manifest.json");
            }
            if (mediaUpload) {
                manifestUrls.add(bbbBaseUrl + "/plugins/vacademy-media-upload/manifest.json");
            }
            if (cameraBackground) {
                manifestUrls.add(bbbBaseUrl + "/plugins/vacademy-camera-background/manifest.json");
            }
            if (aiClass) {
                manifestUrls.add(bbbBaseUrl + "/plugins/vacademy-ai-class/manifest.json");
            }
            StringJoiner manifests = new StringJoiner(",", "[", "]");
            for (String manifestUrl : manifestUrls) {
                manifests.add("{\"url\":\"" + manifestUrl + "\"}");
            }
            params.put("pluginManifests", manifests.toString());
        }

        if (cameraBackground) {
            params.put("clientSettingsOverrideJsonUrl",
                    bbbCallbackBaseUrl + CLIENT_SETTINGS_PATH + "?instituteId=" + instituteId);
        }

        String queryString = buildQueryString(params);
        String checksum = sha256("create" + queryString + secret);
        String url = apiUrl + "/create?" + queryString + "&checksum=" + checksum;

        // Build XML body with custom presentation (institute logo as slide, replaces
        // BBB default)
        String xmlBody = null;
        if (logoUrl != null) {
            xmlBody = "<?xml version='1.0' encoding='UTF-8'?>"
                    + "<modules><module name='presentation'>"
                    + "<document url='" + logoUrl + "' filename='welcome.png'/>"
                    + "</module></modules>";
        }

        // Use POST with XML body if we have a custom presentation, otherwise GET
        String xmlResponse;
        if (xmlBody != null) {
            final String body = xmlBody;
            xmlResponse = webClientBuilder.build()
                    .post().uri(URI.create(url))
                    .header("Content-Type", "application/xml")
                    .bodyValue(body)
                    .retrieve()
                    .onStatus(status -> status.is4xxClientError() || status.is5xxServerError(),
                            resp -> resp.bodyToMono(String.class).map(respBody -> {
                                log.error("[BBB] Create meeting failed: {}", respBody);
                                return new VacademyException("BBB create meeting error: " + respBody);
                            }))
                    .bodyToMono(String.class)
                    .block();
        } else {
            xmlResponse = webClientBuilder.build()
                    .get().uri(URI.create(url))
                    .retrieve()
                    .onStatus(status -> status.is4xxClientError() || status.is5xxServerError(),
                            resp -> resp.bodyToMono(String.class).map(respBody -> {
                                log.error("[BBB] Create meeting failed: {}", respBody);
                                return new VacademyException("BBB create meeting error: " + respBody);
                            }))
                    .bodyToMono(String.class)
                    .block();
        }

        Document doc = parseXml(xmlResponse);
        String returnCode = getXmlText(doc, "returncode");
        if (!"SUCCESS".equals(returnCode)) {
            String msg = getXmlText(doc, "message");
            throw new VacademyException("BBB create meeting failed: " + msg);
        }

        String bbbMeetingId = getXmlText(doc, "meetingID");
        String internalMeetingId = getXmlText(doc, "internalMeetingID");

        // Generic fallback join URLs. These are NOT the path real users take —
        // learners/hosts join via buildJoinUrlForUser (through /meeting/join), which
        // sets their real name + unique userId. We pass a null userID here (instead of
        // the old shared "attendee-id"/"moderator-id") so that IF this fallback URL ever
        // leaks into a real join, BBB assigns each joiner a unique internal id and they
        // don't eject one another via maxUserConcurrentAccesses. The name stays generic
        // because a stored, shared URL cannot know who is joining.
        // These are participant-facing, so they get the institute's custom host when
        // one is set. Note this is a SEPARATE variable — `apiUrl` itself must stay
        // canonical, because it is what the create/end/query calls above and below
        // talk to.
        String joinApiUrl = applyInstituteLiveSessionDomain(apiUrl, instituteId, selectedServer);
        String moderatorJoinUrl = buildJoinUrl(joinApiUrl, secret, bbbMeetingId, "Moderator", null, "MODERATOR");
        String attendeeJoinUrl = buildJoinUrl(joinApiUrl, secret, bbbMeetingId, "Attendee", null, "VIEWER");

        Map<String, Object> raw = new HashMap<>();
        raw.put("meetingID", bbbMeetingId);
        raw.put("internalMeetingID", internalMeetingId);

        // Track which server this meeting is on
        if (selectedServer != null) {
            raw.put("bbbServerId", selectedServer.getId());
            raw.put("bbbServerSlug", selectedServer.getSlug());
            serverRouter.onMeetingCreated(selectedServer.getId());
        }

        return CreateMeetingResponseDTO.builder()
                .providerMeetingId(bbbMeetingId)
                .joinUrl(attendeeJoinUrl)
                .hostUrl(moderatorJoinUrl)
                .provider(MeetingProvider.BBB_MEETING)
                .rawResponse(raw)
                .build();
    }

    /**
     * Build a personalized join URL for a specific user.
     * This is called by the join endpoint to create per-user URLs.
     */
    public String buildJoinUrl(String apiUrl, String secret, String meetingId,
            String fullName, String userId, String role) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("meetingID", meetingId);
        params.put("fullName", fullName);
        // Only send userID when we have a real per-user id. For the generic
        // fallback URLs (see createMeeting) we pass null so BBB assigns a unique
        // internal id per joiner — a shared userID would trip maxUserConcurrentAccesses
        // and eject learners who ever land on the fallback URL.
        if (userId != null && !userId.isBlank()) {
            params.put("userID", userId);
        }
        params.put("role", role);
        params.put("redirect", "true");

        String queryString = buildQueryString(params);
        String checksum = sha256("join" + queryString + secret);
        return apiUrl + "/join?" + queryString + "&checksum=" + checksum;
    }

    /**
     * Build a personalized join URL using stored config.
     * Public method used by the controller for per-user join URLs.
     * Includes per-institute branding via userdata parameters.
     */
    public String buildJoinUrlForUser(String meetingId, String fullName,
            String userId, String role, String instituteId) {
        return buildJoinUrlForUser(meetingId, fullName, userId, role, instituteId, null);
    }

    /**
     * Build a personalized join URL. Uses the schedule's assigned server if available,
     * otherwise falls back to legacy config.
     */
    public String buildJoinUrlForUser(String meetingId, String fullName,
            String userId, String role, String instituteId, String bbbServerId) {
        return buildJoinUrlForUser(meetingId, fullName, userId, role, instituteId, bbbServerId, null);
    }

    /**
     * Build a personalized join URL.
     *
     * @param viewerMicLocked whether this meeting was created with
     *        {@code lockSettingsDisableMic=true}. When true the audio userdata must
     *        leave listen-only available, otherwise a viewer has no way to hear the
     *        class at all. Pass null when the meeting's config isn't known — the
     *        join URL then keeps the historical auto-join-with-microphone behaviour.
     */
    public String buildJoinUrlForUser(String meetingId, String fullName,
            String userId, String role, String instituteId, String bbbServerId,
            Boolean viewerMicLocked) {
        return buildJoinUrlForUser(meetingId, fullName, userId, role, instituteId, bbbServerId,
                viewerMicLocked, null);
    }

    /**
     * Build a personalized join URL.
     *
     * @param activenessToken signed per-learner token for the vacademy-activeness
     *        plugin (see BbbActivenessTokenService), or null when the session did not
     *        opt in / the joiner is not a viewer. Passed as BBB user metadata so the
     *        plugin can read it together with the report URL.
     */
    public String buildJoinUrlForUser(String meetingId, String fullName,
            String userId, String role, String instituteId, String bbbServerId,
            Boolean viewerMicLocked, String activenessToken) {
        return buildJoinUrlForUser(meetingId, fullName, userId, role, instituteId, bbbServerId,
                viewerMicLocked, activenessToken, false);
    }

    /**
     * Build a personalized join URL.
     *
     * @param hideWhiteboardOnJoin the session's bbb_config.hide_whiteboard_on_join:
     *        the joiner starts with the whiteboard/presentation area minimized. BBB
     *        still opens it when the presenter draws, changes slide or shares a screen.
     */
    public String buildJoinUrlForUser(String meetingId, String fullName,
            String userId, String role, String instituteId, String bbbServerId,
            Boolean viewerMicLocked, String activenessToken, boolean hideWhiteboardOnJoin) {
        return buildJoinUrlForUser(meetingId, fullName, userId, role, instituteId, bbbServerId,
                viewerMicLocked, activenessToken, hideWhiteboardOnJoin, null);
    }

    /**
     * As above; {@code hostFeedbackScheduleId} (presenters only) is the class the presenter is asked to
     * write feedback on when they leave: their exit URL then carries it and the admin portal opens the
     * feedback form for that class. Null for a plain exit (feedback off, or not a presenter).
     */
    public String buildJoinUrlForUser(String meetingId, String fullName,
            String userId, String role, String instituteId, String bbbServerId,
            Boolean viewerMicLocked, String activenessToken, boolean hideWhiteboardOnJoin,
            String hostFeedbackScheduleId) {
        return buildJoinUrlForUser(meetingId, fullName, userId, role, instituteId, bbbServerId,
                viewerMicLocked, activenessToken, hideWhiteboardOnJoin, hostFeedbackScheduleId, true);
    }

    /**
     * As above; {@code cameraBackground} is the session's bbb_config.camera_background. False leaves
     * the joiner's own camera background alone even when the institute has a fixed one.
     */
    public String buildJoinUrlForUser(String meetingId, String fullName,
            String userId, String role, String instituteId, String bbbServerId,
            Boolean viewerMicLocked, String activenessToken, boolean hideWhiteboardOnJoin,
            String hostFeedbackScheduleId, boolean cameraBackground) {
        return buildJoinUrlForUser(meetingId, fullName, userId, role, instituteId, bbbServerId,
                viewerMicLocked, activenessToken, hideWhiteboardOnJoin, hostFeedbackScheduleId,
                cameraBackground, null);
    }

    /**
     * As above; {@code sessionBbbConfig} holds the class options for what the host may see about the
     * students: the session's saved bbb_config, or for a date moved into another class's room the
     * stricter of the two ({@link BbbHostView#stricterOf}); null = not known. For a MODERATOR it
     * decides, with the institute's Live Class setting, what the host sees (see {@link BbbHostView}).
     */
    public String buildJoinUrlForUser(String meetingId, String fullName,
            String userId, String role, String instituteId, String bbbServerId,
            Boolean viewerMicLocked, String activenessToken, boolean hideWhiteboardOnJoin,
            String hostFeedbackScheduleId, boolean cameraBackground, Map<String, Object> sessionBbbConfig) {
        return buildJoinUrlForUser(meetingId, fullName, userId, role, instituteId, bbbServerId,
                viewerMicLocked, activenessToken, hideWhiteboardOnJoin, hostFeedbackScheduleId,
                cameraBackground, sessionBbbConfig, Map.of());
    }

    /**
     * As above; {@code aiClassParams} is what the vacademy-ai-class plugin needs from the join link
     * ({@link BbbAiClassTokenService#joinParams}); empty when the class has no AI in it.
     */
    public String buildJoinUrlForUser(String meetingId, String fullName,
            String userId, String role, String instituteId, String bbbServerId,
            Boolean viewerMicLocked, String activenessToken, boolean hideWhiteboardOnJoin,
            String hostFeedbackScheduleId, boolean cameraBackground, Map<String, Object> sessionBbbConfig,
            Map<String, String> aiClassParams) {
        String apiUrl;
        String secret;
        // Kept in scope so the custom-domain rewrite below can tell whether this
        // meeting is on the primary pool server.
        BbbServerPool server = null;
        if (bbbServerId != null) {
            try {
                server = serverRouter.getServer(bbbServerId);
                apiUrl = server.getApiUrl();
                secret = server.getSecret();
            } catch (Exception e) {
                log.warn("[BBB] Failed to resolve server {}, falling back to legacy config", bbbServerId);
                server = null;
                Map<String, Object> cfg = getConfigMap(instituteId);
                apiUrl = (String) cfg.get("apiUrl");
                secret = (String) cfg.get("secret");
            }
        } else {
            Map<String, Object> cfg = getConfigMap(instituteId);
            apiUrl = (String) cfg.get("apiUrl");
            secret = (String) cfg.get("secret");
        }

        // This URL is opened by the participant, so it carries the institute's own
        // live-class host when one is configured. The checksum below is computed
        // over the query string and secret only — BBB does not sign the hostname —
        // so swapping the origin here keeps the link valid.
        apiUrl = applyInstituteLiveSessionDomain(apiUrl, instituteId, server);

        // Build base join params
        Map<String, String> params = new LinkedHashMap<>();
        params.put("meetingID", meetingId);
        params.put("fullName", fullName);
        params.put("userID", userId);
        params.put("role", role);
        params.put("redirect", "true");

        // Per-institute theming via userdata params
        Institute joinInstitute = null;
        if (instituteId != null) {
            try {
                Institute institute = instituteRepository.findById(instituteId).orElse(null);
                joinInstitute = institute;
                if (institute != null && institute.getInstituteThemeCode() != null
                        && !institute.getInstituteThemeCode().isBlank()) {
                    // The theme code is a preset NAME ("primary" = the default orange, "blue", ...)
                    // or a hex. Only a real colour may reach CSS: "--color-primary:primary" is
                    // invalid, which turned every BBB primary button transparent (white text on
                    // the white dialogs) for preset-themed institutes.
                    String color = ThemeColorResolver.resolve(institute.getInstituteThemeCode());
                    if (color != null) {
                        params.put("userdata-bbb_custom_style", bbbThemeStyle(color));
                    }

                    // Skip the "Microphone / Listen only" chooser and echo test
                    params.put("userdata-bbb_auto_join_audio", "true");
                    params.put("userdata-bbb_skip_check_audio", "true");
                    if (BbbAiClassTokenService.aiOnStage(aiClassParams)) {
                        // The AI teacher gives the class. The meeting's microphone lock alone makes BBB
                        // join its learners to listen, and it can be lifted: forced listen-only cannot,
                        // so a host who takes over could let nobody speak. The host joins as ever.
                        if ("MODERATOR".equalsIgnoreCase(role)) {
                            params.put("userdata-bbb_listen_only_mode", "false");
                        }
                    } else if (Boolean.TRUE.equals(viewerMicLocked)) {
                        // The meeting was created with lockSettingsDisableMic=true, so
                        // viewers may ONLY join listen-only. bbb_listen_only_mode=false
                        // means "cannot join audio without a microphone" — together they
                        // leave a viewer with no audio path at all, so it must not be sent
                        // here. bbb_force_listen_only is the matching client-side setting
                        // and, per BBB, does not apply to moderators, so the presenter
                        // still auto-joins with their mic.
                        params.put("userdata-bbb_force_listen_only", "true");
                    } else {
                        params.put("userdata-bbb_listen_only_mode", "false");
                    }
                    // Transparent listen-only (BBB 3.0): a muted/idle student stays on the
                    // cheap shared-audio path instead of holding a FreeSWITCH mic channel,
                    // yet can unmute instantly. This keeps the no-prompt auto-join UX above
                    // while preventing the "N silent mics = N hot channels" CPU blowup.
                    // Forced on per-meeting in case the server default is off/regressed.
                    params.put("userdata-bbb_transparent_listen_only", "true");

                    // Hide the Session Details welcome popup (BBB 3.0+)
                    params.put("userdata-bbb_show_session_details_on_join", "false");
                }
            } catch (Exception e) {
                log.warn("[BBB] Failed to fetch institute theme for join URL: {}", e.getMessage());
            }
        }

        // The meeting-wide logoutURL (set at create) sends everyone to the learner feedback page.
        // A presenter ends the class from the admin side, so their own join sends them back to the
        // admin portal instead (BBB lets a join-level logoutURL override the meeting's).
        if ("MODERATOR".equalsIgnoreCase(role)) {
            String hostExitUrl = hostExitUrl(joinInstitute, hostFeedbackScheduleId,
                    sharedAdminFallback(joinInstitute));
            if (hostExitUrl != null) {
                params.put("logoutURL", hostExitUrl);
            }

            // Students' names / count the host may not see. Added after the theme branch so the
            // institute's colours (same userdata key) are kept and these rules follow them.
            // Empty when nothing is hidden, so the join link stays exactly as before.
            String hostCss = BbbHostView.resolve(sessionBbbConfig,
                    joinInstitute != null ? joinInstitute.getSetting() : null, objectMapper).hostCss();
            if (!hostCss.isEmpty()) {
                params.merge("userdata-bbb_custom_style", hostCss, String::concat);
            }
        }

        // Outside the theme branch above, which only runs for institutes with a theme
        // colour. Applies to every joiner, host included (BBB 3.0 has no presenter check).
        // Never where the AI teacher gives the class: she is shown in that very place.
        boolean aiOnStage = BbbAiClassTokenService.aiOnStage(aiClassParams);
        if (hideWhiteboardOnJoin && !aiOnStage) {
            params.put("userdata-bbb_hide_presentation_on_join", "true");
        }
        if (aiOnStage) {
            // She has the room: the chat, which is closed to learners in her classes, does not stand open beside
            // her, nor does the list of people, in which a learner finds only the host and themselves.
            params.put("userdata-bbb_show_public_chat_on_login", "false");
            if (!"MODERATOR".equalsIgnoreCase(role)) {
                params.put("userdata-bbb_show_participants_on_login", "false");
            }
        }

        // Activeness plugin metadata — deliberately outside the theme branch above, which
        // only runs for institutes with a theme colour. BBB exposes userdata-* to plugins
        // as user metadata; the plugin POSTs its report to the URL with this token.
        if (activenessToken != null) {
            params.put("userdata-vacademy_activeness", activenessToken);
            params.put("userdata-vacademy_activeness_url", bbbCallbackBaseUrl + ACTIVENESS_REPORT_PATH);
        }

        if (aiClassParams != null) {
            params.putAll(aiClassParams);
        }

        // Camera background plugin: tells the plugin to select and lock the institute's image.
        if (cameraBackgroundEnabled && cameraBackground && joinInstitute != null
                && cameraBackgroundService.activeConfig(joinInstitute).isPresent()) {
            params.put("userdata-vacademy_camera_bg", "1");
        }

        // Media upload plugin: moderators only, so learners never see the upload button.
        if ("MODERATOR".equalsIgnoreCase(role) && mediaUploadTokenService.isEnabledFor(instituteId)) {
            String uploadToken = mediaUploadTokenService.mintJoinToken(meetingId, userId);
            if (uploadToken != null) {
                params.put("userdata-vacademy_media_upload", uploadToken);
                params.put("userdata-vacademy_media_upload_url", bbbCallbackBaseUrl + MEDIA_UPLOAD_PATH);
            }
        }

        String queryString = buildQueryString(params);
        String checksum = sha256("join" + queryString + secret);
        return apiUrl + "/join?" + queryString + "&checksum=" + checksum;
    }

    /**
     * Where a presenter lands when they leave or end a class: the institute's admin portal live classes
     * page (their own portal), falling back to the teacher portal. With a {@code feedbackScheduleId} the
     * link also names the class, and the portal opens the tutor feedback form for it. Null when neither
     * portal is configured, in which case the meeting's own logoutURL still applies.
     */
    static String hostExitUrl(Institute institute, String feedbackScheduleId) {
        return hostExitUrl(institute, feedbackScheduleId, null);
    }

    /**
     * As above; {@code fallbackBase} is used only when the institute has neither an admin nor a teacher
     * portal URL (null = no override then).
     */
    static String hostExitUrl(Institute institute, String feedbackScheduleId, String fallbackBase) {
        if (institute == null) {
            return null;
        }
        String base = institute.getAdminPortalBaseUrl();
        if (base == null || base.isBlank()) {
            base = institute.getTeacherPortalBaseUrl();
        }
        if (base == null || base.isBlank()) {
            base = fallbackBase;
        }
        if (base == null || base.isBlank()) {
            return null;
        }
        base = base.trim();
        if (!base.startsWith("http")) {
            base = "https://" + base;
        }
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        String url = base + HOST_EXIT_PATH;
        if (feedbackScheduleId != null && !feedbackScheduleId.isBlank()) {
            url += "?" + HOST_FEEDBACK_PARAM + "="
                    + java.net.URLEncoder.encode(feedbackScheduleId, java.nio.charset.StandardCharsets.UTF_8);
        }
        return url;
    }

    /**
     * The shared admin app for an institute that has no portal URL of its own, or null. Only for an
     * institute on a Vacademy-hosted learner portal: a white-label institute (its own domain) must never
     * be sent to a Vacademy address.
     */
    private String sharedAdminFallback(Institute institute) {
        if (institute == null || defaultHostExitBase == null || defaultHostExitBase.isBlank()) {
            return null;
        }
        String learner = institute.getLearnerPortalBaseUrl();
        if (learner == null || learner.isBlank()) {
            return null;
        }
        String host = learner.trim().replaceFirst("^(?i)https?://", "");
        int cut = host.indexOf('/');
        if (cut >= 0) {
            host = host.substring(0, cut);
        }
        int colon = host.indexOf(':');
        if (colon >= 0) {
            host = host.substring(0, colon);
        }
        host = host.toLowerCase(java.util.Locale.ROOT);
        String base = vacademyBaseDomain == null ? "" : vacademyBaseDomain.trim().toLowerCase(java.util.Locale.ROOT);
        if (base.isEmpty() || !(host.equals(base) || host.endsWith("." + base))) {
            return null;
        }
        return defaultHostExitBase;
    }

    static String hostExitUrl(Institute institute) {
        return hostExitUrl(institute, null);
    }

    // -----------------------------------------------------------------------
    // Check if meeting is running
    // -----------------------------------------------------------------------

    /**
     * Calls BBB's isMeetingRunning API to check if the meeting is still active.
     * Returns false if the meeting was force-ended or never started.
     */
    public boolean isMeetingRunning(String meetingId, String instituteId) {
        return isMeetingRunning(meetingId, instituteId, null);
    }

    /**
     * Check if meeting is running. Uses the schedule's assigned server if available.
     */
    public boolean isMeetingRunning(String meetingId, String instituteId, String bbbServerId) {
        try {
            String apiUrl;
            String secret;
            if (bbbServerId != null) {
                try {
                    BbbServerPool server = serverRouter.getServer(bbbServerId);
                    apiUrl = server.getApiUrl();
                    secret = server.getSecret();
                } catch (Exception e) {
                    Map<String, Object> cfg = getConfigMap(instituteId);
                    apiUrl = (String) cfg.get("apiUrl");
                    secret = (String) cfg.get("secret");
                }
            } else {
                Map<String, Object> cfg = getConfigMap(instituteId);
                apiUrl = (String) cfg.get("apiUrl");
                secret = (String) cfg.get("secret");
            }

            Map<String, String> params = new LinkedHashMap<>();
            params.put("meetingID", meetingId);

            String queryString = buildQueryString(params);
            String checksum = sha256("isMeetingRunning" + queryString + secret);
            String url = apiUrl + "/isMeetingRunning?" + queryString + "&checksum=" + checksum;

            String xmlResponse = webClientBuilder.build()
                    .get().uri(URI.create(url))
                    .retrieve()
                    .bodyToMono(String.class)
                    .block();

            Document doc = parseXml(xmlResponse);
            String returnCode = getXmlText(doc, "returncode");
            if (!"SUCCESS".equals(returnCode)) {
                // BBB answers SUCCESS/running=false for an ended or unknown meeting, so a failure
                // here means our request was refused (e.g. checksumError = wrong secret).
                log.error("[BBB] isMeetingRunning refused for meetingId={} serverId={}: {}",
                        meetingId, bbbServerId, getXmlText(doc, "messageKey"));
                return false;
            }
            String running = getXmlText(doc, "running");
            return "true".equalsIgnoreCase(running);
        } catch (Exception e) {
            log.warn("[BBB] isMeetingRunning check failed for meetingId={}: {}", meetingId, e.getMessage());
            return false;
        }
    }

    // -----------------------------------------------------------------------
    // Get recordings
    // -----------------------------------------------------------------------

    @Override
    public List<MeetingRecordingDTO> getRecordings(String providerMeetingId, String instituteId) {
        return getRecordings(providerMeetingId, instituteId, null);
    }

    /**
     * Get recordings from the correct server. Uses bbbServerId if available.
     */
    public List<MeetingRecordingDTO> getRecordings(String providerMeetingId, String instituteId, String bbbServerId) {
        String apiUrl;
        String secret;
        if (bbbServerId != null) {
            try {
                BbbServerPool server = serverRouter.getServer(bbbServerId);
                apiUrl = server.getApiUrl();
                secret = server.getSecret();
            } catch (Exception e) {
                Map<String, Object> cfg = getConfigMap(instituteId);
                apiUrl = (String) cfg.get("apiUrl");
                secret = (String) cfg.get("secret");
            }
        } else {
            Map<String, Object> cfg = getConfigMap(instituteId);
            apiUrl = (String) cfg.get("apiUrl");
            secret = (String) cfg.get("secret");
        }

        Map<String, String> params = new LinkedHashMap<>();
        params.put("meetingID", providerMeetingId);

        String queryString = buildQueryString(params);
        String checksum = sha256("getRecordings" + queryString + secret);
        String url = apiUrl + "/getRecordings?" + queryString + "&checksum=" + checksum;

        String xmlResponse;
        try {
            xmlResponse = webClientBuilder.build()
                    .get().uri(URI.create(url))
                    .retrieve()
                    .bodyToMono(String.class)
                    .block();
        } catch (Exception e) {
            log.warn("[BBB] getRecordings failed for meetingId={}: {}", providerMeetingId, e.getMessage());
            return List.of();
        }

        Document doc = parseXml(xmlResponse);
        if (!"SUCCESS".equals(getXmlText(doc, "returncode"))) {
            log.warn("[BBB] getRecordings returned non-SUCCESS for meetingId={}", providerMeetingId);
            return List.of();
        }

        List<MeetingRecordingDTO> recordings = new ArrayList<>();
        NodeList recordingNodes = doc.getElementsByTagName("recording");
        for (int i = 0; i < recordingNodes.getLength(); i++) {
            Element rec = (Element) recordingNodes.item(i);
            String recordId = getChildText(rec, "recordID");
            long startTimeMs = Long.parseLong(getChildText(rec, "startTime", "0"));
            long endTimeMs = Long.parseLong(getChildText(rec, "endTime", "0"));
            long durationSecs = (endTimeMs - startTimeMs) / 1000;
            String startTimeIso = new Date(startTimeMs).toInstant().toString();

            // BBB's getRecordings only advertises the HTML playback page as a format
            // (type=presentation, url=https://.../playback/presentation/...). The actual
            // MP4 files are produced and uploaded to S3 by our post-publish hook on the
            // BBB server, not exposed by BBB's API. So we emit a single metadata-only
            // DTO (no downloadable URL) — recovery of missing MP4s requires re-running
            // the post-publish hook on the BBB host, not this sync endpoint.
            recordings.add(MeetingRecordingDTO.builder()
                    .recordingId(recordId)
                    .bbbInternalId(recordId)
                    .durationSeconds(durationSecs)
                    .startTime(startTimeIso)
                    .providerMeetingId(providerMeetingId)
                    .build());
        }
        return recordings;
    }

    // -----------------------------------------------------------------------
    // Delete recording from BBB server
    // -----------------------------------------------------------------------

    /**
     * Calls BBB's deleteRecordings API to remove a recording from the BBB server.
     * Only deletes from BBB — S3/Vacademy file storage is untouched.
     *
     * @param recordingId BBB recordID (e.g. "abc123-content")
     * @param bbbServerId pool server ID to route to (null = legacy config)
     * @return true if BBB confirmed deletion, false if it failed or was not found
     */
    public boolean deleteRecording(String recordingId, String bbbServerId) {
        String apiUrl;
        String secret;
        if (bbbServerId != null) {
            try {
                BbbServerPool server = serverRouter.getServer(bbbServerId);
                apiUrl = server.getApiUrl();
                secret = server.getSecret();
            } catch (Exception e) {
                log.warn("[BBB] deleteRecording: failed to resolve server {}, falling back to legacy config", bbbServerId);
                Map<String, Object> cfg = getConfigMap(null);
                apiUrl = (String) cfg.get("apiUrl");
                secret = (String) cfg.get("secret");
            }
        } else {
            Map<String, Object> cfg = getConfigMap(null);
            apiUrl = (String) cfg.get("apiUrl");
            secret = (String) cfg.get("secret");
        }

        Map<String, String> params = new LinkedHashMap<>();
        params.put("recordID", recordingId);

        String queryString = buildQueryString(params);
        String checksum = sha256("deleteRecordings" + queryString + secret);
        String url = apiUrl + "/deleteRecordings?" + queryString + "&checksum=" + checksum;

        try {
            String xmlResponse = webClientBuilder.build()
                    .get().uri(URI.create(url))
                    .retrieve()
                    .bodyToMono(String.class)
                    .block();

            Document doc = parseXml(xmlResponse);
            String returnCode = getXmlText(doc, "returncode");
            if ("SUCCESS".equals(returnCode)) {
                log.info("[BBB] Deleted recording {} from BBB server", recordingId);
                return true;
            } else {
                String msg = getXmlText(doc, "message");
                log.warn("[BBB] deleteRecordings returned non-SUCCESS for recordingId={}: {}", recordingId, msg);
                return false;
            }
        } catch (Exception e) {
            log.warn("[BBB] deleteRecording failed for recordingId={}: {}", recordingId, e.getMessage());
            return false;
        }
    }

    // -----------------------------------------------------------------------
    // Live state (via getMeetingInfo) — used to guard destructive actions
    // -----------------------------------------------------------------------

    /** Minimal live state of a BBB meeting: who is in it and how old it is. */
    public record MeetingLiveState(int participantCount, long createTimeMillis) {
    }

    /**
     * Participant count and creation time for a meeting, or empty when BBB does
     * not know it (already ended and cleaned up) or the lookup fails.
     *
     * Callers MUST treat empty as "no information — proceed". This exists only to
     * block a destructive action; failing closed would permanently trap a teacher
     * whose class really has ended and who needs to start a fresh room.
     */
    public Optional<MeetingLiveState> getMeetingLiveState(String providerMeetingId, String bbbServerId) {
        if (providerMeetingId == null || providerMeetingId.isBlank()) {
            return Optional.empty();
        }
        try {
            String apiUrl;
            String secret;
            BbbServerPool server = serverRouter.getServer(bbbServerId);
            apiUrl = server.getApiUrl();
            secret = server.getSecret();

            Map<String, String> params = new LinkedHashMap<>();
            params.put("meetingID", providerMeetingId);
            String queryString = buildQueryString(params);
            String checksum = sha256("getMeetingInfo" + queryString + secret);
            String url = apiUrl + "/getMeetingInfo?" + queryString + "&checksum=" + checksum;

            String xmlResponse = webClientBuilder.build()
                    .get().uri(URI.create(url))
                    .retrieve()
                    .bodyToMono(String.class)
                    .block();

            Document doc = parseXml(xmlResponse);
            if (!"SUCCESS".equals(getXmlText(doc, "returncode"))) {
                // Meeting unknown to BBB — nothing to protect.
                return Optional.empty();
            }
            int participants = parseIntSafe(getXmlText(doc, "participantCount"));
            long createTime = 0L;
            try {
                createTime = Long.parseLong(getXmlText(doc, "createTime").trim());
            } catch (Exception ignored) {
                // Age check is skipped when createTime is unusable.
            }
            return Optional.of(new MeetingLiveState(participants, createTime));
        } catch (Exception e) {
            log.warn("[BBB] getMeetingLiveState failed for meetingId={}: {}", providerMeetingId, e.getMessage());
            return Optional.empty();
        }
    }

    /** What BBB says about a room that nobody is in. */
    public enum RoomState {
        /** BBB has the room and it has not ended, so a join link still works. */
        OPEN,
        /** The room ended, or BBB no longer knows it. */
        ENDED,
        /** BBB could not be asked. Never treat this as ended: people may be inside. */
        UNKNOWN
    }

    /** Tells a room that is only empty from one that is over; {@code isMeetingRunning} is false for both. */
    public RoomState getRoomState(String providerMeetingId, String bbbServerId) {
        try {
            BbbServerPool server = serverRouter.getServer(bbbServerId);
            Map<String, String> params = new LinkedHashMap<>();
            params.put("meetingID", providerMeetingId);
            String queryString = buildQueryString(params);
            String checksum = sha256("getMeetingInfo" + queryString + server.getSecret());
            return roomStateOf(webClientBuilder.build()
                    .get().uri(URI.create(server.getApiUrl() + "/getMeetingInfo?" + queryString + "&checksum=" + checksum))
                    .retrieve()
                    .bodyToMono(String.class)
                    .block());
        } catch (Exception e) {
            log.warn("[BBB] getRoomState failed for meetingId={}: {}", providerMeetingId, e.getMessage());
            return RoomState.UNKNOWN;
        }
    }

    /** Reads a getMeetingInfo answer. */
    RoomState roomStateOf(String xmlResponse) {
        try {
            Document doc = parseXml(xmlResponse);
            if (!"SUCCESS".equals(getXmlText(doc, "returncode"))) {
                return "notFound".equals(getXmlText(doc, "messageKey")) ? RoomState.ENDED : RoomState.UNKNOWN;
            }
            // BBB keeps an ended room for a while; its end time is 0 until it ends.
            String endTime = getXmlText(doc, "endTime");
            boolean over = "true".equalsIgnoreCase(getXmlText(doc, "hasBeenForciblyEnded"))
                    || (endTime != null && !endTime.isBlank() && !"0".equals(endTime.trim()));
            return over ? RoomState.ENDED : RoomState.OPEN;
        } catch (Exception e) {
            return RoomState.UNKNOWN;
        }
    }

    /**
     * Where the learner app should show this class: "IN_APP" (inside the app, in a
     * frame) or "EXTERNAL" (a new tab / Chrome / Safari — the behaviour every app
     * had before in-app classes). IN_APP needs all of:
     * <ul>
     *   <li>the app said which client it is (old apps send nothing → EXTERNAL),</li>
     *   <li>that client is allowed ({@code bbb.inapp.clients}, default "web"),</li>
     *   <li>the institute is switched on ({@code bbb.inapp.institute-ids}),</li>
     *   <li>the meeting itself was created frame-capable (meta vacademy-inapp=1) —
     *       meetings created before the switch, or by an older backend, still need
     *       bbb-web's cookie and would fail inside a frame.</li>
     * </ul>
     * Fails closed: any doubt or lookup error means EXTERNAL.
     */
    public String resolveOpenMode(String instituteId, String client, String providerMeetingId, String bbbServerId) {
        if (client == null || client.isBlank() || !isInAppEnabled(instituteId)) {
            return "EXTERNAL";
        }
        boolean clientAllowed = false;
        for (String c : (inAppClients == null ? "" : inAppClients).split(",")) {
            if (c.trim().equalsIgnoreCase(client.trim())) {
                clientAllowed = true;
                break;
            }
        }
        if (!clientAllowed) {
            return "EXTERNAL";
        }
        return isMeetingInAppCapable(providerMeetingId, bbbServerId) ? "IN_APP" : "EXTERNAL";
    }

    /** True only when BBB confirms the meeting carries meta vacademy-inapp=1. */
    private boolean isMeetingInAppCapable(String providerMeetingId, String bbbServerId) {
        if (providerMeetingId == null || providerMeetingId.isBlank()) {
            return false;
        }
        try {
            BbbServerPool server = serverRouter.getServer(bbbServerId);
            Map<String, String> params = new LinkedHashMap<>();
            params.put("meetingID", providerMeetingId);
            String queryString = buildQueryString(params);
            String checksum = sha256("getMeetingInfo" + queryString + server.getSecret());
            String url = server.getApiUrl() + "/getMeetingInfo?" + queryString + "&checksum=" + checksum;
            String xmlResponse = webClientBuilder.build()
                    .get().uri(URI.create(url))
                    .retrieve()
                    .bodyToMono(String.class)
                    .block();
            Document doc = parseXml(xmlResponse);
            if (!"SUCCESS".equals(getXmlText(doc, "returncode"))) {
                return false;
            }
            String tag = getXmlText(doc, "vacademy-inapp");
            return tag != null && "1".equals(tag.trim());
        } catch (Exception e) {
            log.warn("[BBB] in-app capability lookup failed for meetingId={}: {}", providerMeetingId, e.getMessage());
            return false;
        }
    }

    // -----------------------------------------------------------------------
    // Get attendance (via getMeetingInfo)
    // -----------------------------------------------------------------------

    @Override
    public List<MeetingAttendeeDTO> getAttendance(String providerMeetingId, String instituteId) {
        return getAttendance(providerMeetingId, instituteId, null);
    }

    /**
     * Get attendance from the correct server. Uses bbbServerId if available.
     */
    public List<MeetingAttendeeDTO> getAttendance(String providerMeetingId, String instituteId, String bbbServerId) {
        String apiUrl;
        String secret;
        if (bbbServerId != null) {
            try {
                BbbServerPool server = serverRouter.getServer(bbbServerId);
                apiUrl = server.getApiUrl();
                secret = server.getSecret();
            } catch (Exception e) {
                Map<String, Object> cfg = getConfigMap(instituteId);
                apiUrl = (String) cfg.get("apiUrl");
                secret = (String) cfg.get("secret");
            }
        } else {
            Map<String, Object> cfg = getConfigMap(instituteId);
            apiUrl = (String) cfg.get("apiUrl");
            secret = (String) cfg.get("secret");
        }

        Map<String, String> params = new LinkedHashMap<>();
        params.put("meetingID", providerMeetingId);

        String queryString = buildQueryString(params);
        String checksum = sha256("getMeetingInfo" + queryString + secret);
        String url = apiUrl + "/getMeetingInfo?" + queryString + "&checksum=" + checksum;

        String xmlResponse;
        try {
            xmlResponse = webClientBuilder.build()
                    .get().uri(URI.create(url))
                    .retrieve()
                    .bodyToMono(String.class)
                    .block();
        } catch (Exception e) {
            log.warn("[BBB] getMeetingInfo failed for meetingId={}: {}", providerMeetingId, e.getMessage());
            return List.of();
        }

        Document doc = parseXml(xmlResponse);
        if (!"SUCCESS".equals(getXmlText(doc, "returncode"))) {
            log.warn("[BBB] getMeetingInfo returned non-SUCCESS for meetingId={}", providerMeetingId);
            return List.of();
        }

        List<MeetingAttendeeDTO> attendees = new ArrayList<>();
        NodeList attendeeNodes = doc.getElementsByTagName("attendee");
        for (int i = 0; i < attendeeNodes.getLength(); i++) {
            Element att = (Element) attendeeNodes.item(i);
            attendees.add(MeetingAttendeeDTO.builder()
                    .name(getChildText(att, "fullName", ""))
                    .email(getChildText(att, "userID", ""))
                    .joinTime(null)
                    .leaveTime(null)
                    .durationMinutes(0)
                    .build());
        }
        return attendees;
    }

    /**
     * Every meeting currently RUNNING on one BBB server, in a single API call.
     *
     * <p>Deliberately server-scoped rather than meeting-scoped: {@code isMeetingRunning} costs one
     * HTTP round trip per meeting, which does not scale to polling a whole institute. BBB's
     * {@code getMeetings} returns the entire running set — with live participant counts and the
     * attendee list — for the same single call, so cost is O(servers) not O(meetings).
     *
     * <p>Takes apiUrl/secret directly so a caller iterating {@code bbb_server_pool} does not pay a
     * config lookup per server.
     *
     * @return running meetings keyed by provider meeting id; empty on any failure (never throws —
     *         a polling caller must not be broken by one unreachable server)
     */
    public Map<String, BbbRunningMeetingDTO> getRunningMeetings(String apiUrl, String secret) {
        try {
            String queryString = "";
            String checksum = sha256("getMeetings" + queryString + secret);
            String url = apiUrl + "/getMeetings?checksum=" + checksum;

            String xmlResponse = webClientBuilder.build()
                    .get().uri(URI.create(url))
                    .retrieve()
                    .bodyToMono(String.class)
                    .block();

            Document doc = parseXml(xmlResponse);
            if (!"SUCCESS".equals(getXmlText(doc, "returncode"))) {
                log.warn("[BBB] getMeetings returned non-SUCCESS for {}", apiUrl);
                return Map.of();
            }

            Map<String, BbbRunningMeetingDTO> running = new LinkedHashMap<>();
            NodeList meetingNodes = doc.getElementsByTagName("meeting");
            for (int i = 0; i < meetingNodes.getLength(); i++) {
                Element m = (Element) meetingNodes.item(i);
                if (!"true".equalsIgnoreCase(getChildText(m, "running", "false"))) {
                    continue;
                }
                String meetingId = getChildText(m, "meetingID", "");
                if (meetingId.isBlank()) {
                    continue;
                }

                Set<String> attendeeIds = new LinkedHashSet<>();
                Map<String, String> attendeeNames = new LinkedHashMap<>();
                Set<String> moderatorIds = new LinkedHashSet<>();
                int moderators = 0;
                NodeList attendeeNodes = m.getElementsByTagName("attendee");
                for (int a = 0; a < attendeeNodes.getLength(); a++) {
                    Element att = (Element) attendeeNodes.item(a);
                    String userId = getChildText(att, "userID", "");
                    if (!userId.isBlank()) {
                        attendeeIds.add(userId);
                        String fullName = getChildText(att, "fullName", "");
                        if (!fullName.isBlank()) {
                            attendeeNames.put(userId, fullName);
                        }
                    }
                    if ("MODERATOR".equalsIgnoreCase(getChildText(att, "role", ""))) {
                        moderators++;
                        if (!userId.isBlank()) {
                            moderatorIds.add(userId);
                        }
                    }
                }

                running.put(meetingId, BbbRunningMeetingDTO.builder()
                        .meetingId(meetingId)
                        .participantCount(parseIntSafe(getChildText(m, "participantCount", "0")))
                        .moderatorCount(moderators)
                        .videoCount(parseIntSafe(getChildText(m, "videoCount", "0")))
                        .voiceCount(parseIntSafe(getChildText(m, "voiceParticipantCount", "0")))
                        .attendeeIds(attendeeIds)
                        .attendeeNames(attendeeNames)
                        .moderatorIds(moderatorIds)
                        .build());
            }
            return running;

        } catch (Exception e) {
            log.warn("[BBB] getMeetings failed for {}: {}", apiUrl, e.getMessage());
            return Map.of();
        }
    }

    private static int parseIntSafe(String v) {
        try {
            return Integer.parseInt(v.trim());
        } catch (Exception e) {
            return 0;
        }
    }

    @Override
    public UserScheduleAvailabilityDTO checkUserAvailability(
            String requestedStartTimeIso, int durationMinutes, String instituteId, String vendorUserId) {
        // BBB does not track user schedules — always available
        return UserScheduleAvailabilityDTO.builder()
                .available(true)
                .conflicts(List.of())
                .build();
    }

    // -----------------------------------------------------------------------
    // Helpers
    // -----------------------------------------------------------------------

    /** The shared secrets of every BBB server this platform uses: the pool's, and the older single config. */
    public java.util.Set<String> sharedSecrets(String instituteId) {
        java.util.Set<String> secrets = new java.util.LinkedHashSet<>();
        serverRouter.getAllServers().forEach(s -> secrets.add(s.getSecret()));
        try {
            secrets.add((String) getConfigMap(instituteId).get("secret"));
        } catch (Exception e) {
            log.debug("[BBB] No single-server config for institute {}", instituteId);
        }
        secrets.remove(null);
        return secrets;
    }

    /**
     * Load BBB config. For BBB, config is Vacademy-level (instituteId may be null).
     */
    Map<String, Object> getConfigMap(String instituteId) {
        Optional<LiveSessionProviderConfig> config;
        String provider = MeetingProvider.BBB_MEETING.name();

        // Try institute-specific first, then fall back to Vacademy-level (null
        // instituteId)
        if (instituteId != null) {
            config = configRepository.findByInstituteIdAndProviderAndStatusIn(instituteId, provider, ACTIVE);
            if (config.isEmpty()) {
                config = configRepository.findByProviderAndStatusIn(provider, ACTIVE);
            }
        } else {
            config = configRepository.findByProviderAndStatusIn(provider, ACTIVE);
        }

        if (config.isEmpty()) {
            throw new VacademyException("BBB provider not configured");
        }

        try {
            return objectMapper.readValue(config.get().getConfigJson(),
                    new TypeReference<Map<String, Object>>() {
                    });
        } catch (Exception e) {
            throw new VacademyException("Failed to read BBB config");
        }
    }

    /**
     * Validates a BBB secret sent by the post-publish script.
     * Checks against ALL pool server secrets (any match = valid)
     * and falls back to legacy provider config if pool is empty.
     */
    public boolean validateBbbSecret(String secret) {
        if (secret == null || secret.isBlank())
            return false;
        try {
            // Check against all pool server secrets first
            List<BbbServerPool> servers = serverRouter.getAllEnabledServers();
            for (BbbServerPool server : servers) {
                if (secret.equals(server.getSecret())) {
                    return true;
                }
            }
            // Fallback: check legacy provider config
            var config = configRepository.findByProviderAndStatusIn(
                    MeetingProvider.BBB_MEETING.name(), ACTIVE);
            if (config.isEmpty())
                return false;
            Map<String, Object> cfg = objectMapper.readValue(config.get().getConfigJson(),
                    new TypeReference<Map<String, Object>>() {
                    });
            return secret.equals(cfg.get("secret"));
        } catch (Exception e) {
            log.warn("[BBB] Failed to validate secret: {}", e.getMessage());
            return false;
        }
    }

    /**
     * The session's camera_background switch. Only an explicit false turns the institute background
     * off: a missing key, or a null stored by a client that never sent it, keeps it on.
     */
    public static boolean cameraBackgroundNotOptedOut(Map<String, Object> cfg) {
        Object v = cfg.get("camera_background");
        return !(Boolean.FALSE.equals(v) || (v instanceof String s && "false".equalsIgnoreCase(s.trim())));
    }

    private static boolean boolOrDefault(Map<String, Object> map, String key, boolean defaultValue) {
        if (!map.containsKey(key))
            return defaultValue;
        Object val = map.get(key);
        if (val instanceof Boolean)
            return (Boolean) val;
        return Boolean.parseBoolean(String.valueOf(val));
    }

    private static int intOrDefault(Map<String, Object> map, String key, int defaultValue) {
        if (!map.containsKey(key))
            return defaultValue;
        Object val = map.get(key);
        if (val instanceof Number)
            return ((Number) val).intValue();
        try {
            return Integer.parseInt(String.valueOf(val).trim());
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    // -----------------------------------------------------------------------
    // Per-institute live-class domain (white-labelling)
    // -----------------------------------------------------------------------

    /** Plain hostname: dot-separated labels ending in a 2+ letter TLD. */
    private static final java.util.regex.Pattern LIVE_SESSION_HOST = java.util.regex.Pattern
            .compile("^(?=.{1,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,}$");

    /**
     * Normalise a custom live-class host to a bare hostname, or null when it is
     * absent or is not a plain hostname.
     *
     * This value ends up as the origin of a URL we redirect learners to, so it is
     * validated rather than trusted: scheme, path and userinfo are stripped, and
     * anything left carrying a port or not matching a hostname shape is rejected
     * outright (null) instead of being silently patched into something plausible.
     *
     * Accepts "meet.zoeedtech.com", "https://meet.zoeedtech.com" and
     * "https://meet.zoeedtech.com/" alike; all normalise to the bare host.
     */
    public static String normalizeLiveSessionHost(String raw) {
        if (raw == null) {
            return null;
        }
        String host = raw.trim().toLowerCase();
        if (host.isEmpty()) {
            return null;
        }
        host = host.replaceFirst("^[a-z][a-z0-9+.\\-]*://", ""); // scheme
        host = host.replaceFirst("/.*$", ""); // path
        host = host.replaceFirst("^[^@]*@", ""); // userinfo
        if (host.isEmpty() || host.indexOf(':') >= 0) { // no ports
            return null;
        }
        return LIVE_SESSION_HOST.matcher(host).matches() ? host : null;
    }

    /**
     * Swap the origin of a BBB API URL for the institute's own live-class host,
     * leaving the path intact. Returns {@code apiUrl} unchanged whenever the
     * rewrite does not apply — this method never throws.
     *
     * Call this ONLY for URLs a participant will open. Control-plane calls
     * (create / isMeetingRunning / getRecordings / getAttendance) must keep using
     * the pool server's own api_url, so that a broken custom domain costs
     * branding on a link and never a class.
     *
     * @param server the pool server the meeting was placed on, or null when the
     *        legacy single-server config path was used. The rewrite is skipped for
     *        any non-primary server: the institute's A record points at the
     *        primary box, so branding a URL that resolves elsewhere would send the
     *        learner to a server without their meeting.
     */
    /** Below this, BBB's white text and icons on the brand colour are hard to read (amber #FFB300 is 1.8:1). */
    private static final double MIN_WHITE_TEXT_CONTRAST = 2.5;

    /**
     * The institute colour as BBB 3.0's CSS custom properties. --color-primary is BBB's main
     * accent (palette.js); the button hover/active backgrounds would otherwise fall back to BBB's
     * blue, so a tapped button flipped colour.
     */
    static String bbbThemeStyle(String color) {
        String c = bbbBrandColor(color);
        return ":root{"
                + "--color-primary:" + c + ";"
                + "--color-link:" + c + ";"
                + "--btn-primary-bg:" + c + ";"
                + "--btn-primary-hover-bg:" + c + ";"
                + "--btn-primary-active-bg:" + c + ";"
                + "}";
    }

    /**
     * BBB draws white text and icons on its accent (buttons, the banner, the + menu). A brand
     * colour too light for that (amber, light yellows) is darkened in 10% steps until white
     * reads on it; every other colour is used exactly as the institute chose it.
     */
    static String bbbBrandColor(String color) {
        if (contrastWithWhite(color) >= MIN_WHITE_TEXT_CONTRAST) return color;
        int[] rgb = rgb(color);
        for (int step = 0; step < 10 && contrastWithWhite(hex(rgb)) < MIN_WHITE_TEXT_CONTRAST; step++) {
            for (int i = 0; i < 3; i++) rgb[i] = (int) Math.round(rgb[i] * 0.9);
        }
        return hex(rgb);
    }

    private static int[] rgb(String color) {
        String h = color.startsWith("#") ? color.substring(1) : color;
        if (h.length() == 3) {
            h = "" + h.charAt(0) + h.charAt(0) + h.charAt(1) + h.charAt(1) + h.charAt(2) + h.charAt(2);
        }
        return new int[] {
            Integer.parseInt(h.substring(0, 2), 16),
            Integer.parseInt(h.substring(2, 4), 16),
            Integer.parseInt(h.substring(4, 6), 16),
        };
    }

    private static String hex(int[] rgb) {
        return String.format("#%02X%02X%02X", rgb[0], rgb[1], rgb[2]);
    }

    /** WCAG contrast ratio of white against a "#RGB" / "#RRGGBB" / "#RRGGBBAA" colour. */
    static double contrastWithWhite(String hex) {
        int[] rgb = rgb(hex);
        double r = channel(rgb[0]);
        double g = channel(rgb[1]);
        double b = channel(rgb[2]);
        double luminance = 0.2126 * r + 0.7152 * g + 0.0722 * b;
        return 1.05 / (luminance + 0.05);
    }

    private static double channel(int value) {
        double c = value / 255.0;
        return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }

    private String applyInstituteLiveSessionDomain(String apiUrl, String instituteId,
            BbbServerPool server) {
        if (apiUrl == null || instituteId == null) {
            return apiUrl;
        }
        if (server != null && !serverRouter.isPrimary(server)) {
            log.debug("[BBB] Meeting is on non-primary server {} — keeping canonical join host",
                    server.getSlug());
            return apiUrl;
        }
        try {
            Institute institute = instituteRepository.findById(instituteId).orElse(null);
            if (institute == null) {
                return apiUrl;
            }
            String host = normalizeLiveSessionHost(institute.getLiveSessionBaseUrl());
            if (host == null) {
                return apiUrl;
            }
            URI uri = URI.create(apiUrl);
            String path = uri.getRawPath() == null ? "" : uri.getRawPath();
            String rewritten = "https://" + host + path;
            log.info("[BBB] Join host for institute {}: {} -> {}", instituteId, uri.getHost(), host);
            return rewritten;
        } catch (Exception e) {
            log.warn("[BBB] Could not apply custom live-class domain for institute {}: {}",
                    instituteId, e.getMessage());
            return apiUrl;
        }
    }

    private String buildQueryString(Map<String, String> params) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> entry : params.entrySet()) {
            if (sb.length() > 0)
                sb.append("&");
            sb.append(URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8))
                    .append("=")
                    .append(URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8));
        }
        return sb.toString();
    }

    static String sha256(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : hash) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (Exception e) {
            throw new VacademyException("SHA-256 hashing failed");
        }
    }

    private Document parseXml(String xml) {
        if (xml == null || xml.isBlank()) {
            throw new VacademyException("BBB returned empty response");
        }
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            // Prevent XXE attacks
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            return factory.newDocumentBuilder()
                    .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
        } catch (VacademyException ve) {
            throw ve;
        } catch (Exception e) {
            throw new VacademyException("Failed to parse BBB XML response: " + e.getMessage());
        }
    }

    private String getXmlText(Document doc, String tagName) {
        NodeList nodes = doc.getElementsByTagName(tagName);
        return nodes.getLength() > 0 ? nodes.item(0).getTextContent() : "";
    }

    private String getChildText(Element parent, String tagName) {
        return getChildText(parent, tagName, "");
    }

    private String getChildText(Element parent, String tagName, String defaultValue) {
        NodeList nodes = parent.getElementsByTagName(tagName);
        return nodes.getLength() > 0 ? nodes.item(0).getTextContent() : defaultValue;
    }
}
