import { Badge } from '@/components/ui/badge';
import { PencilSimple, FileText, Plus, Info, CheckCircle } from '@phosphor-icons/react';
import { AiMark } from '@/components/design-system/ai-mark';
import { useTranslation } from 'react-i18next';
import { CriteriaSource } from '../../../-services/criteria-services';

interface CriteriaStatusBadgeProps {
    /** 'ai-check' = no criteria on the question, but the AI copy check has its own for it. */
    status: CriteriaSource | 'ai-check' | 'not-added';
    onClick: () => void;
    onPreview?: () => void;
    className?: string;
}

export const CriteriaStatusBadge = ({
    status,
    onClick,
    onPreview,
    className = '',
}: CriteriaStatusBadgeProps) => {
    const { t } = useTranslation('assessmentCriteriaStatusBadge');

    const getBadgeConfig = () => {
        switch (status) {
            case 'ai':
                return {
                    icon: <AiMark size={14} />,
                    label: t('labels.aiGenerated'),
                    bgClass: 'bg-neutral-100 border-neutral-200',
                    textClass: 'text-neutral-700',
                };
            case 'manual':
                return {
                    icon: <PencilSimple size={14} weight="bold" />,
                    label: t('labels.manual'),
                    bgClass: 'bg-neutral-100 border-neutral-200',
                    textClass: 'text-neutral-700',
                };
            case 'template':
                return {
                    icon: <FileText size={14} />,
                    label: t('labels.template'),
                    bgClass: 'bg-neutral-100 border-neutral-200',
                    textClass: 'text-neutral-700',
                };
            case 'ai-check':
                return {
                    icon: <CheckCircle size={14} weight="fill" />,
                    label: t('labels.aiCheck'),
                    bgClass: 'bg-neutral-100 border-neutral-200',
                    textClass: 'text-neutral-700',
                };
            case 'not-added':
            default:
                return {
                    icon: <Plus size={14} weight="bold" />,
                    label: t('labels.notAdded'),
                    bgClass: 'bg-gray-50 border-gray-300',
                    textClass: 'text-gray-600',
                };
        }
    };

    const config = getBadgeConfig();
    const hasPreview = onPreview && status !== 'not-added';

    return (
        <div className={`flex items-center gap-1 ${className}`}>
            <button
                type="button"
                onClick={onClick}
                className={`inline-flex items-center gap-1.5 rounded-md border px-2.5 py-1 transition-all hover:opacity-80 hover:shadow-sm ${config.bgClass} ${config.textClass}`}
            >
                {config.icon}
                <span className="text-xs font-medium">{config.label}</span>
            </button>
            {hasPreview && (
                <button
                    type="button"
                    onClick={(e) => {
                        e.stopPropagation();
                        onPreview();
                    }}
                    className="flex items-center justify-center rounded-full p-1 transition-colors hover:bg-neutral-100"
                    title={t('previewTooltip')}
                >
                    <Info size={16} className="text-neutral-600" />
                </button>
            )}
        </div>
    );
};
