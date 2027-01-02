import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { isAdminForInstitute } from '@/lib/auth/roleUtils';
import { useLeadSettings } from '@/hooks/use-lead-settings';

/** Whether this user may edit or delete lead lists; the server applies the same rule. */
export const useCanEditCampaigns = (): boolean => {
    const { campaignEditAdminOnly } = useLeadSettings();
    return !campaignEditAdminOnly || isAdminForInstitute(getCurrentInstituteId());
};
