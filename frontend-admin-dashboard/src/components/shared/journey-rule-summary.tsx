/**
 * One line saying what a journey status does to a learner ("Class reminders stop · Fee reminders
 * continue · Materials stay"), from its "What each status keeps" rule. Used by the status change
 * dialog, the journey status card and the settings table.
 */
import { useTranslation } from 'react-i18next';
import { cn } from '@/lib/utils';
import {
    journeyRuleEffect,
    type JourneyContentAccess,
    type JourneyStatusRule,
} from '@/services/journey-status';

/** The parts of the line, in order: fee, class, materials, recordings, then billing for a pause. */
export const useJourneyRuleParts = () => {
    const { t } = useTranslation('manageStudentsJourney');
    return (rule: JourneyStatusRule): string[] => {
        const access = (what: 'materials' | 'recordings', a: JourneyContentAccess) =>
            t(`rule.${what}.${a}`);
        const parts = [
            rule.fee_reminders ? t('rule.feeOn') : t('rule.feeOff'),
            rule.class_reminders ? t('rule.classOn') : t('rule.classOff'),
            access('materials', rule.materials),
            access('recordings', rule.recordings),
        ];
        if (journeyRuleEffect(rule) === 'PAUSE') parts.push(t('rule.billingPaused'));
        return parts;
    };
};

export const JourneyRuleSummary = ({
    rule,
    className,
}: {
    rule: JourneyStatusRule;
    className?: string;
}) => {
    const { t } = useTranslation('manageStudentsJourney');
    const parts = useJourneyRuleParts();
    const effect = journeyRuleEffect(rule);
    return (
        <p className={cn('text-caption text-neutral-600', className)}>
            {effect === 'NONE' ? t('rule.allNormal') : parts(rule).join(' · ')}
        </p>
    );
};
