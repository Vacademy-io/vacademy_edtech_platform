import type { CrmBlockId } from '@/routes/dashboard/-services/crm-dashboard';

/**
 * The CRM block the Lead Lists page reads: the numbers of each list. One array for the cards and
 * the table, so the page sends a single crm-dashboard request and both reuse it.
 */
export const LEAD_LIST_BLOCKS: CrmBlockId[] = ['list_stats'];
