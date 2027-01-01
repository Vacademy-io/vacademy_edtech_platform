package vacademy.io.admin_core_service.features.institute.enums;

public enum SettingKeyEnums {
    // Scheduled push reporting. One blob holds many schedules (frequency,
    // sections, scope, recipients); the tick reads it hourly and resolves each
    // schedule against the institute's own timezone. Read/write via
    // GenericSettingStrategy like any other key — no bespoke config table.
    REPORT_SETTING,
    // Learning Reports → Batch: which sections a generated batch report renders and the quiz
    // pass mark (BatchReportSettingConfig). GenericSettingStrategy, no bespoke table.
    BATCH_REPORT_SETTING,
    NAMING_SETTING,
    COURSE_SETTING,
    CERTIFICATE_SETTING,
    CUSTOM_FIELD_SETTING,
    LMS_SETTING,
    ROLE_DISPLAY_SETTING,
    LEAD_SETTING,
    DOUBT_MANAGEMENT_SETTING,
    LIVE_SESSION_SETTING,
    AUDIENCE_ROLE_ACCESS,
    SLIDE_DOWNLOAD_PERMISSION_SETTING,
    SLIDE_CONTENT_PROTECTION_SETTING,
    // Per-role screenshot / screen-recording block ({"version":1,"roles":{"LEARNER":{"enabled":true,
    // "mobile":true,"desktop":true,"web":true}}}). Read by the apps from the institute details;
    // absent = captures allowed. Written by institute ADMINs only (InstituteSettingAccessGuard).
    SCREEN_CAPTURE_PROTECTION_SETTING,
    // Per-role name + last-4-digits mark over lessons ({"version":1,"roles":{"LEARNER":{"enabled":false}}}).
    // Absent = on for learners, off for everyone else. Written by institute ADMINs only.
    SLIDE_WATERMARK_SETTING,
    AI_CALLING_SETTING,
    CRM_INTELLIGENCE_SETTING,
    VOICE_CALLING_SETTING,
    PARENT_SETTING,
    // Role-based institute color theme (brand/accent/nav) — see
    // GenericSettingStrategy for read/write; institute_theme_code on the
    // Institute entity remains the legacy single-hue fallback.
    THEME_SETTING,
    ONBOARDING_SETTING,
    // Admissions set-up: the kind of institute (school, university, coaching) and whether every
    // new lead is asked for a session and course. See intake/service/AdmissionSetup.
    ADMISSION_SETUP,
    // Daily-engagement knobs: dailyItemCap (how many tasks a learner sees per day
    // across ALL their batches), minScrollPercent / minReadSeconds (what counts as
    // having read something), allowUnverifiedScoreBonus (whether a self-reported
    // game score may earn score-proportional points). Read via
    // EngagementSettingsService; every value has a working default.
    ENGAGEMENT_SETTING,
    // Institute-level language/i18n preferences (default locale, enabled
    // locales) — tags must come from vacademy.io.common.core.i18n.LocaleRegistry.
    // Read/write handled by GenericSettingStrategy like any other key.
    LANGUAGE_SETTING,
    // Institute-level payment behaviour. Currently carries
    // packageSessionRenewalSchedulerEnabled (default false): opts the institute
    // into the daily enrolment-policy expiry/renewal scan
    // (PackageSessionScheduler.processPackageSessionRenewals). Read/write via
    // GenericSettingStrategy; absence of the key means everything stays off.
    PAYMENT_SETTING,
    // Institute-wide offline content download master switch + defaults
    // ({"enabled": false, "revalidationDays": 7, "maxDevices": 2}). enabled=false
    // zeroes out every per-node offline permission regardless of course/rule
    // settings (OfflineAccessResolver). Read/write via OfflineSettingService,
    // which layers on GenericSettingStrategy like any other key.
    OFFLINE_ACCESS_SETTING,
    // Whether STAFF see the LLM-analytics insight reports (activity_log.processed_json)
    // that the pipeline already produces per attempt ({"adminActivityInsightsEnabled":
    // false}). Read/write via GenericSettingStrategy like any other key; absence of the
    // key means off. Deliberately opt-in: an institute should choose to expose AI-written
    // commentary about a learner rather than find it already exposed.
    // NOTE: learner-side visibility is NOT here. It rides on the existing
    // canViewReports permission in STUDENT_DISPLAY_SETTING, which already gates the
    // My Reports section the insights tab lives inside.
    AI_INSIGHTS_SETTING,
    // MCP (Model Context Protocol) server: whether an institute's staff may
    // connect their own AI apps (Claude, ChatGPT, Cursor) to Vacademy, which
    // roles may do so, and which tools are exposed
    // ({"enabled": false, "allowed_roles": ["ADMIN"], "enabled_tools": [],
    //   "role_overrides": {}}). Written here via GenericSettingStrategy; read and
    // enforced by ai_service (app/mcp/access.py), which owns the MCP server.
    // Deliberately opt-in: absence of the key means the server is off, and
    // learner roles are stripped from allowed_roles server-side regardless.
    MCP_SERVER_SETTING,
    // Class notes (Teach mode): {"autoShareWithLearners": false}. Only decides the
    // starting value of shared_with_learners on a NEW class record; the teacher can
    // still share or unshare each record. Absence of the key means not shared.
    // Read by ClassNotesService; written via GenericSettingStrategy like any other key.
    CLASS_NOTES_SETTING,
    // Branch lectures: data { "branchLectures": boolean }. When true, a branch-scoped staff
    // member (custom role + faculty batch grants) may write only chapters linked solely to
    // their own batches; shared chapters, subjects and modules are read-only for them.
    // Absence of the key means off: no checks at all. Read by ContentScopeGuard; written
    // via GenericSettingStrategy like any other key.
    CONTENT_OWNERSHIP_SETTING,
    // Centres: data { "scopeFinanceToCentre": boolean }. When true, a staff member who holds
    // a centre (sub-organisation) assignment and is not an institute ADMIN sees fee, payment,
    // invoice and attendance lists and totals for their own centres only, and is refused on
    // another centre's learner. Absence of the key means off: nobody is narrowed. Read by
    // CentreScopeGuard; written via GenericSettingStrategy like any other key.
    CENTRE_SETTING,
    // Fee controls: data { "dayClose": boolean, "maxBackdateDays": number|null,
    // "allowFutureDatedPayments": boolean, ... }. Opt-in limits on hand-recorded fee
    // payments: closing a day's collection, and how far from today a payment may be dated.
    // Absence of the key means none apply. Read by FeeControlSettings / FeeControlGuard;
    // written via GenericSettingStrategy like any other key (institute admin only).
    FEE_CONTROL_SETTING,
    // Teacher scope: data { "enabled": boolean }. When true, a staff member holding TEACHER but not
    // ADMIN sees only the courses, batches and learners of their ACTIVE faculty assignments
    // (none when they have none). Absence of the key means off. Read by TeacherScopeService;
    // written via GenericSettingStrategy like any other key (institute admin only).
    TEACHER_SCOPE_SETTING
}
