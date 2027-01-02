import { useTranslation } from 'react-i18next';
import { Flag, UsersThree } from '@phosphor-icons/react';
import { DoubtBoardGroupBy } from '../../-stores/view-store';
import { Segmented } from '@/components/design-system/segmented';

/** Assignee ⇄ Status column layout for the board. Same look as the Inbox/Board switch. */
export const BoardGroupByToggle = ({
    value,
    onChange,
}: {
    value: DoubtBoardGroupBy;
    onChange: (next: DoubtBoardGroupBy) => void;
}) => {
    const { t } = useTranslation('studyLibraryDoubtBoard');
    const options: { value: DoubtBoardGroupBy; label: string; icon: typeof Flag }[] = [
        { value: 'assignee', label: t('groupBy.assignee'), icon: UsersThree },
        { value: 'status', label: t('groupBy.status'), icon: Flag },
    ];
    return (
        <Segmented
            asTabs
            label={t('groupBy.label')}
            size="small"
            value={value}
            onChange={onChange}
            options={options.map(({ value: v, label, icon: Icon }) => ({
                value: v,
                label: label,
                icon: Icon,
            }))}
        />
    );
};
