import { ChalkboardSimple } from '@phosphor-icons/react';
import { useNavigate } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';

/** Opens the class board of one batch (the board itself is a lazy-loaded route). */
export function ClassBoardButton({ packageSessionId }: { packageSessionId: string }) {
    const { t } = useTranslation('classBoard');
    const navigate = useNavigate();
    return (
        <MyButton
            type="button"
            buttonType="secondary"
            scale="small"
            onClick={() =>
                void navigate({
                    to: '/study-library/class-board',
                    search: { packageSessionId },
                })
            }
        >
            <ChalkboardSimple size={16} />
            {t('entry.button')}
        </MyButton>
    );
}
