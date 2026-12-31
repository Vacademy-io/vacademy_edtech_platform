/** Every CRM Dashboard card, top to bottom. */
export type CrmDashboardWidgetId =
    | 'quickActions'
    | 'hero'
    | 'today'
    | 'kpis'
    | 'insights'
    | 'pipeline'
    | 'sources'
    | 'followups'
    | 'attention'
    | 'counsellors'
    | 'calls'
    | 'lists'
    | 'quality'
    | 'money';

export const CRM_DASHBOARD_WIDGET_IDS: CrmDashboardWidgetId[] = [
    'quickActions',
    // What is waiting for someone comes before how the month went.
    'today',
    'hero',
    'kpis',
    'insights',
    'pipeline',
    'sources',
    'followups',
    'attention',
    'counsellors',
    'calls',
    'lists',
    'quality',
    'money',
];
