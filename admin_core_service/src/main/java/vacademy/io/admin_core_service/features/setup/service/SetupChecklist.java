package vacademy.io.admin_core_service.features.setup.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * What an institute has set up for admissions and what is still missing, as a list a person (or the
 * assistant) can walk through in order. Pure: it turns counts into items, and reads nothing itself.
 *
 * A count of -1 means "could not be read"; such an item is left out instead of being called missing.
 * Nothing here is ever required of an institute: MISSING only says what the next useful step is.
 */
public final class SetupChecklist {

    public static final String DONE = "DONE", PARTIAL = "PARTIAL", MISSING = "MISSING", NOT_NEEDED = "NOT_NEEDED";
    private static final String HUB = "/audience-manager/onboarding";

    private SetupChecklist() {}

    /** Everything the checklist is built from. Counts are for the one institute. */
    public record Facts(String kind, String instituteType, long sessions, String sessionNames, long courses,
                        long batches, long batchesWithFeePlan, long counsellors, long leadStages,
                        long admissionStages, long leadLists, long intakes, long intakesOpen,
                        long intakesWithProcess, boolean asksEveryLead, long departmentCourses,
                        long electiveGroups, boolean whatsapp, boolean aiCalling, long automations,
                        long leadsToAsk) {}

    /** SCHOOL, UNIVERSITY or COACHING from the saved set-up, else guessed from the type given at signup. */
    public static String kindOf(String savedKind, String instituteType) {
        if (savedKind != null && List.of("SCHOOL", "UNIVERSITY", "COACHING").contains(savedKind)) return savedKind;
        String type = instituteType == null ? "" : instituteType.toLowerCase(Locale.ROOT);
        if (type.contains("school")) return "SCHOOL";
        if (type.contains("universit") || type.contains("college")) return "UNIVERSITY";
        if (type.contains("coach") || type.contains("tuition")) return "COACHING";
        return null;
    }

    public static String templateOf(String kind) {
        if ("UNIVERSITY".equals(kind)) return "college";
        if ("COACHING".equals(kind)) return "coaching";
        return "school";
    }

    public static List<Map<String, Object>> items(Facts f) {
        String kind = kindOf(f.kind(), f.instituteType());
        boolean school = "SCHOOL".equals(kind), college = "UNIVERSITY".equals(kind);
        String classes = school ? "classes" : college ? "programmes" : "courses";
        List<Map<String, Object>> out = new ArrayList<>();

        add(out, "kind", "Kind of institute", f.kind() != null ? DONE : MISSING,
                f.kind() != null ? "Set to " + label(f.kind()) + "."
                        : kind != null ? "Not chosen yet. Signup says " + label(kind) + "." : "Not chosen yet.",
                "It decides which questions, lead stages and admission steps are suggested.",
                HUB, "setup.set_kind", 0);

        add(out, "session", "Academic session", state(f.sessions()),
                f.sessions() > 0 ? f.sessions() + " in use: " + f.sessionNames() + "." : "No session yet.",
                "Students, fees and admissions are all filed under a session such as 2027-28.",
                "/manage-institute/sessions", "setup.add_classes", f.sessions());

        add(out, "classes", cap(classes) + " and batches", state(f.batches()),
                f.batches() > 0 ? f.courses() + " " + classes + ", " + f.batches() + " batches."
                        : "No " + classes + " yet.",
                "Leads, applications and students all point at a " + (school ? "class" : "course") + ".",
                "/study-library/courses", "setup.add_classes", f.batches());

        if (f.batches() > 0 && f.batchesWithFeePlan() >= 0) {
            add(out, "fee_plans", "Fee plans", f.batchesWithFeePlan() == 0 ? MISSING
                            : f.batchesWithFeePlan() < f.batches() ? PARTIAL : DONE,
                    f.batchesWithFeePlan() + " of " + f.batches() + " batches have a fee plan.",
                    "With a plan on the batch, a newly admitted student is billed automatically.",
                    "/financial-management/fee-plans", null, 1);
        }

        add(out, "counsellors", "Counsellors", state(f.counsellors()),
                f.counsellors() > 0 ? f.counsellors() + " counsellors share new leads."
                        : "No counsellor is set to receive new leads.",
                "New enquiries are handed to a counsellor automatically, so none is left waiting.",
                "/settings/leads/pools", null, f.counsellors());

        if (f.leadStages() >= 0) {
            add(out, "lead_stages", "Lead stages", f.admissionStages() > 0 ? DONE : f.leadStages() > 0 ? PARTIAL : MISSING,
                    f.admissionStages() > 0 ? f.leadStages() + " stages, including admission stages."
                            : f.leadStages() + " stages, but none for admissions (campus visit, form given, offer).",
                    "Stages show where each enquiry stands, from first call to admission.",
                    "/settings?selectedTab=leadSettings", kind == null ? null : "setup.add_lead_stages", 1);
        }

        add(out, "lead_lists", "Lead lists and enquiry form", state(f.leadLists()),
                f.leadLists() > 0 ? f.leadLists() + " lead lists." : "No lead list yet.",
                "Each list has its own enquiry form link for the website, ads or the front desk.",
                "/audience-manager/list", null, f.leadLists());

        if (f.intakes() >= 0) {
            add(out, "intake", "Intake open for admissions", f.intakesOpen() > 0 ? DONE : f.intakes() > 0 ? PARTIAL : MISSING,
                    f.intakesOpen() > 0 ? f.intakesOpen() + " open now."
                            : f.intakes() > 0 ? f.intakes() + " intakes, none open today." : "No intake yet.",
                    "An intake says which session you are admitting for, the " + classes + " on offer and the seats.",
                    HUB + "?tab=intakes", f.batches() > 0 ? "setup.create_intake" : null, 1);

            add(out, "admission_process", "Admission process", f.intakes() > 0 && f.intakesWithProcess() >= f.intakes() ? DONE
                            : f.intakesWithProcess() > 0 ? PARTIAL : MISSING,
                    f.intakesWithProcess() + " of " + f.intakes() + " intakes have their admission steps.",
                    "The steps an applicant goes through: form, fee, documents, test or interview, offer, enrolment.",
                    HUB + "?tab=flows&template=" + templateOf(kind), null, 1);
        }

        add(out, "ask_every_lead", "Ask every lead which session and course", f.asksEveryLead() ? DONE : MISSING,
                (f.asksEveryLead() ? "On." : "Off.") + (f.leadsToAsk() > 0
                        ? " " + f.leadsToAsk() + " leads of the last 90 days have no session or course yet." : ""),
                "Never required: a lead who does not know yet is kept and marked \"To ask\".",
                HUB, "setup.set_kind", 1);

        if (college) {
            add(out, "departments", "Departments", state(f.departmentCourses()),
                    f.departmentCourses() > 0 ? f.departmentCourses() + " programmes sit in a department."
                            : "No programme is in a department.",
                    "Applications and fees can be seen department by department.",
                    HUB + "?tab=departments", null, f.departmentCourses());
        }
        if (school) {
            add(out, "electives", "Optional subjects", f.electiveGroups() > 0 ? DONE : NOT_NEEDED,
                    f.electiveGroups() > 0 ? f.electiveGroups() + " groups of optional subjects."
                            : "None. Only needed if students choose subjects, such as a third language.",
                    "Each student sees only the subjects they chose.",
                    HUB + "?tab=electives", null, 1);
        }

        add(out, "whatsapp", "WhatsApp", f.whatsapp() ? DONE : MISSING,
                f.whatsapp() ? "A WhatsApp number is connected." : "No WhatsApp number is connected.",
                "Enquiry replies, reminders and the admissions chatbot go out from your own number.",
                "/settings?selectedTab=whatsapp", null, 1);

        add(out, "ai_calling", "AI calling", f.aiCalling() ? DONE : MISSING,
                f.aiCalling() ? "On." : "Off.",
                "A new enquiry gets a call within a minute, and the outcome is written on the lead.",
                "/settings?selectedTab=aiCalling", null, 1);

        add(out, "automations", "Automations", state(f.automations()),
                f.automations() > 0 ? f.automations() + " running." : "None running.",
                "For example: a new enquiry gets a WhatsApp message and a call without anyone lifting a finger.",
                "/workflow/list", null, f.automations());
        return out;
    }

    private static String state(long count) {
        return count > 0 ? DONE : MISSING;
    }

    private static String label(String kind) {
        return switch (kind) {
            case "SCHOOL" -> "School";
            case "UNIVERSITY" -> "College or university";
            case "COACHING" -> "Coaching";
            default -> kind;
        };
    }

    private static String cap(String s) {
        return s.substring(0, 1).toUpperCase(Locale.ROOT) + s.substring(1);
    }

    /** Skips an item whose count could not be read (negative). */
    private static void add(List<Map<String, Object>> out, String key, String title, String state, String detail,
                            String why, String page, String canDo, long readable) {
        if (readable < 0) return;
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("key", key);
        item.put("title", title);
        item.put("state", state);
        item.put("detail", detail);
        item.put("why_it_matters", why);
        item.put("page", page);
        item.put("can_do", DONE.equals(state) && !"kind".equals(key) && !"ask_every_lead".equals(key) ? null : canDo);
        out.add(item);
    }
}
