/** One kind of email the platform sends by itself. */
export interface AutomaticEmail {
    /**
     * The `source` its sender stamps on the outgoing email. notification-service matches on that
     * exact string, so only list keys that a sender really uses.
     */
    keys: string[];
    label: string;
    description: string;
    /**
     * Receipts and login details: never from an address with a daily limit, a weekend pause or an
     * unsubscribe list. The server enforces the same rule.
     */
    mustArrive?: boolean;
}

export const AUTOMATIC_EMAILS: AutomaticEmail[] = [
    {
        keys: ['AUDIENCE_FORM_SUBMISSION'],
        label: 'Lead form: thank-you',
        description: 'Sent to someone who fills a lead form.',
    },
    {
        keys: ['LEAD_ALERT'],
        label: 'Lead form: team alert',
        description: 'Tells your team a new lead came in.',
    },
    {
        keys: [
            'ENQUIRY_FORM_SUBMISSION',
            'APPLICATION_FORM_SUBMISSION',
            'ADMISSION_FORM_SUBMISSION',
        ],
        label: 'Enquiry, application and admission',
        description: 'Confirmations sent to parents, with their login details.',
    },
    {
        keys: ['MEETING_BOOKING'],
        label: 'Meeting bookings',
        description: 'Confirmations for booked meetings.',
    },
    {
        keys: ['LEARNER_ENROLL'],
        label: 'Course enrolment',
        description: 'The welcome email when a learner is enrolled.',
    },
    {
        keys: [
            'auth-service',
            'USER_CREDENTIALS',
            'LEARNER_CREDENTIALS_SHARED',
            'LEARNER_PASSWORD_RESET',
            'GUARDIAN_ACCOUNT_CREATED',
            'TEAM_INVITE',
        ],
        label: 'Login details, passwords and staff invites',
        description: 'Welcome, forgot password, shared login details and team invitations.',
        mustArrive: true,
    },
    {
        keys: ['PAYMENT_CONFIRMATION', 'INVOICE', 'SCHOOL_FEE_RECEIPT', 'APPLICATION_FEE_RECEIPT'],
        label: 'Payments, invoices and fee receipts',
        description: 'Payment confirmations, invoices and receipts.',
        mustArrive: true,
    },
    {
        keys: ['ADMIN_CORE'],
        label: 'Live classes',
        description: 'Class created, changed, reminder, started and attendance.',
    },
    {
        keys: ['ASSESSMENT', 'ASSESSMENT_REPORT', 'ASSESSMENT_REPORT_PARENT'],
        label: 'Assessments and results',
        description: 'Assessment notices, results and updated results.',
    },
    {
        keys: ['LMS_REPORT', 'STUDENT_REPORT'],
        label: 'Student reports',
        description: 'Daily, weekly and monthly progress reports, and AI reports.',
    },
    {
        keys: ['SCHEDULED_REPORT'],
        label: 'Scheduled management reports',
        description: 'Reports sent to your team from Settings → Scheduled reports.',
    },
    {
        keys: ['CERTIFICATE_ISSUED'],
        label: 'Certificates',
        description: 'Sent when a learner is awarded a certificate.',
    },
    {
        keys: ['DOUBT'],
        label: 'Doubts',
        description: 'New doubts to staff, and answers to learners.',
    },
    {
        keys: ['MENTORSHIP'],
        label: 'Mentorship',
        description: 'Mentor assigned, sessions booked, cancelled and reminders.',
    },
    {
        keys: ['REFERRAL_INVITATION', 'REFERRAL_BENEFIT'],
        label: 'Referrals',
        description: 'Referral invitations and rewards.',
    },
    {
        keys: ['daily_enrollment_check'],
        label: 'Membership expiry',
        description: 'Access is about to end, or has ended.',
    },
    {
        keys: ['HR_PAYSLIP', 'HR_NOTICE'],
        label: 'HR and payslips',
        description: 'Payslips, leave, claims and other staff notices.',
    },
    {
        keys: ['REVIEW_ALERT'],
        label: 'Website reviews',
        description: 'Tells your team a new review came in.',
    },
];
