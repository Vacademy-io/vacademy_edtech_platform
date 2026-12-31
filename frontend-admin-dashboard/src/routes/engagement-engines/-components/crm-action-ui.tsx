import type { Icon } from '@phosphor-icons/react';
import { CalendarPlus, NotePencil, PhoneCall, Siren, Tag } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { Chip } from './engine-ui';
import type { CrmActionType } from '../-types/actions';

export const CRM_ACTION_ICON: Record<CrmActionType, Icon> = {
    ADD_NOTE: NotePencil,
    CREATE_FOLLOWUP: CalendarPlus,
    ESCALATE: Siren,
    UPDATE_STATUS: Tag,
    SCHEDULE_AI_CALL: PhoneCall,
};

/** The action a CRM task proposes, by name: "Follow-up", "Status change", ... */
export function CrmActionChip({ type }: { type: CrmActionType }) {
    const { t } = useTranslation('engagementEnginesActions');
    return <Chip label={t(`types.${type}.label`)} />;
}
