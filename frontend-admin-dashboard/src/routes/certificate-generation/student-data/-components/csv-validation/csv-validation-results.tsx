import { CsvValidationResult } from '@/types/certificate/certificate-types';
import { formatValidationError, formatValidationWarning } from '../../-utils/csv-validation';
import { CheckCircle, XCircle } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';
import { codeToWords } from '@/lib/formatters';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';

interface CsvValidationResultsProps {
    validationResult: CsvValidationResult;
}

export const CsvValidationResults = ({ validationResult }: CsvValidationResultsProps) => {
    const { t } = useTranslation('certificateGenerationCsvValidationResults');
    const [showDetails, setShowDetails] = useState(false);

    const { isValid, errors, warnings } = validationResult;
    const hasErrors = errors.length > 0;
    const hasWarnings = warnings.length > 0;

    const groups = [
        {
            key: 'errors',
            title: t('errorsHeading', { count: errors.length }),
            dot: 'bg-danger-500',
            rows: errors.map((error) => ({ text: formatValidationError(error), type: error.type })),
        },
        {
            key: 'warnings',
            title: t('warningsHeading', { count: warnings.length }),
            dot: 'bg-warning-500',
            rows: warnings.map((warning) => ({
                text: formatValidationWarning(warning),
                type: warning.type,
            })),
        },
    ].filter((group) => group.rows.length > 0);

    return (
        <div className="rounded-lg border border-neutral-200 bg-white">
            <div className="flex items-start justify-between gap-3 px-4 py-3">
                <div className="flex min-w-0 items-start gap-2">
                    {isValid ? (
                        <CheckCircle
                            weight="fill"
                            className="mt-0.5 size-4 shrink-0 text-success-600"
                        />
                    ) : (
                        <XCircle weight="fill" className="mt-0.5 size-4 shrink-0 text-danger-600" />
                    )}
                    <div className="min-w-0">
                        <h4 className="text-body font-semibold text-neutral-900">
                            {isValid ? t('validationPassed') : t('validationFailed')}
                        </h4>
                        <p className="text-caption text-neutral-600">
                            {hasErrors && t('errorsCount', { count: errors.length })}
                            {hasErrors && hasWarnings && ' · '}
                            {hasWarnings && t('warningsCount', { count: warnings.length })}
                            {!hasErrors && !hasWarnings && t('allChecksPassed')}
                        </p>
                    </div>
                </div>
                {(hasErrors || hasWarnings) && (
                    <button
                        type="button"
                        aria-expanded={showDetails}
                        onClick={() => setShowDetails(!showDetails)}
                        className="shrink-0 text-caption font-medium text-primary-600 hover:underline"
                    >
                        {showDetails ? t('hideDetails') : t('showDetails')}
                    </button>
                )}
            </div>

            {showDetails && (hasErrors || hasWarnings) && (
                <div className="flex flex-col gap-4 border-t border-neutral-200 p-4">
                    {groups.map((group) => (
                        <section key={group.key}>
                            <h5 className="mb-1 text-caption font-medium text-neutral-600">
                                {group.title}
                            </h5>
                            <ul className="divide-y divide-neutral-100">
                                {group.rows.map((row, index) => (
                                    <li key={index} className="flex items-start gap-2 py-2">
                                        <span
                                            aria-hidden
                                            className={cn(
                                                'mt-1.5 size-1.5 shrink-0 rounded-full',
                                                group.dot
                                            )}
                                        />
                                        <span className="min-w-0 flex-1 text-body text-neutral-900">
                                            {row.text}
                                        </span>
                                        {row.type && (
                                            <span className="shrink-0 text-caption text-neutral-600">
                                                {codeToWords(row.type)}
                                            </span>
                                        )}
                                    </li>
                                ))}
                            </ul>
                        </section>
                    ))}

                    <div className="rounded-lg border border-neutral-200 bg-neutral-50 p-3 text-caption text-neutral-700">
                        <p className="mb-1 font-medium">{t('requirementsHeading')}</p>
                        <ul className="list-disc space-y-0.5 ps-4">
                            <li>{t('requirementFirstColumns')}</li>
                            <li>{t('requirementAllSelectedIncluded')}</li>
                            <li>{t('requirementNoExtraStudents')}</li>
                            <li>{t('requirementUniqueHeaders')}</li>
                            <li>{t('requirementFileSize')}</li>
                        </ul>
                    </div>
                </div>
            )}
        </div>
    );
};
