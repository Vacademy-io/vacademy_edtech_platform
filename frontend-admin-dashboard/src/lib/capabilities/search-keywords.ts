/**
 * Everyday words people type for a page, by built-in tab id. Search matches
 * them as well as the tab's own name, so "fees", "whatsapp", "exam" or
 * "salary" find the right page even when the menu calls it something else.
 * English only for now: most admins search in English.
 */
const TAB_SEARCH_WORDS: Record<string, string> = {
    dashboard: 'home overview stats summary',
    leads: 'enquiry enquiries inquiry prospects lead list pipeline follow up followup',
    'manage-contacts': 'contacts people phonebook students learners members parents',
    calling: 'call phone dialer ai calling telecaller voice bot',
    meetings: 'meeting appointment demo booking calendar slot',
    mentorship: 'mentor counselling counsellor counselor guidance',
    admissions: 'admission application form enrol enroll enrolment registration join',
    'onboarding-flows':
        'onboarding joining checklist new student documents admission steps induction',
    'fee-management':
        'fees fee payment payments installment instalment invoice receipt dues collection pay',
    'membership-management': 'membership subscription plan renew renewal expiry',
    'erp-finance': 'accounts ledger journal expenses bookkeeping',
    communications:
        'whatsapp email sms message messages announcement notification broadcast template inbox chat',
    'website-forms-performance': 'website analytics visits traffic forms landing page conversions',
    website: 'website site builder landing page blog seo pages domain site assistant chatbot',
    'product-pages': 'product pages landing page course page sales page checkout',
    'ads-campaigns':
        'ads ad spend meta facebook google ads utm campaigns social posts instagram linkedin',
    'chatbot-flows': 'whatsapp chatbot bot flows auto reply',
    'engagement-engines': 'drip nurture campaign sequence',
    'manage-institute': 'batches staff team users teachers roles branches institute profile',
    automations: 'workflow automation trigger rules',
    'admin-activity-logs': 'audit log history who changed',
    'live-activity': 'online active users now',
    'lms-dashboard': 'learning overview',
    courses: 'course program programme class subject batch syllabus',
    'course-creation': 'create course new course build course',
    'live-sessions': 'live class zoom meet schedule timetable online class attendance recording',
    'course-planning-logging': 'lesson plan logbook syllabus planner',
    'learning-reports': 'report reports progress analytics performance attendance',
    'gamification-points': 'points badges leaderboard rewards',
    'learning-engagement': 'engagement streaks',
    'doubt-management': 'doubts doubt questions ask',
    'student-ai': 'chatbot tutor ai student assistant',
    surveys: 'survey feedback questionnaire poll form culture satisfaction nps responses anonymous',
    'assessments-tests':
        'exam exams test tests quiz assessment marks results evaluation paper grading',
    'question-banks': 'question bank questions paper papers',
    'question-library': 'content library videos pdf notes material',
    'ai-tools-tab': 'ai generate',
    'knowledge-base-tab': 'knowledge docs documents',
    'learner-home': 'student app home page portal',
    'access-passes': 'pass passes access code',
    'erp-people': 'employees staff hr',
    'erp-attendance': 'attendance staff attendance check in',
    'erp-payroll': 'salary payroll payslip pay slip',
    'erp-leave': 'leave holiday time off',
    'commerce-orders': 'orders sales shop',
    'commerce-products': 'products items shop',
    'commerce-inventory': 'stock inventory',
    'commerce-pos': 'pos billing counter',
};

export function tabSearchWords(tabId: string | undefined): string {
    return (tabId && TAB_SEARCH_WORDS[tabId]) || '';
}

const QUESTION_START =
    /^(how|what|why|where|when|which|who|can|could|should|is|are|do|does|show|list|give|tell|find|help|explain)\b/i;

/**
 * Whether the query reads like a question for the assistant rather than a name
 * to look up: "how do I add a batch", "show unpaid fees this month?".
 */
export function looksLikeQuestion(query: string): boolean {
    const q = query.trim();
    if (!q) return false;
    if (q.endsWith('?')) return true;
    const words = q.split(/\s+/).length;
    return (QUESTION_START.test(q) && words >= 2) || words >= 5;
}
