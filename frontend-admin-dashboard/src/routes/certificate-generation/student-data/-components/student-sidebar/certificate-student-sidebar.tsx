import { useTranslation } from 'react-i18next';
import {
    CertificateStudentData,
    CertificateGenerationSession,
} from '@/types/certificate/certificate-types';
import { SidebarContent, SidebarHeader } from '@/components/ui/sidebar';
import {
    User,
    EnvelopeSimple,
    Phone,
    GraduationCap,
    Hash,
    Calendar,
    FileCsv,
} from '@phosphor-icons/react';
import { cn } from '@/lib/utils';
import { EmptyState } from '@/components/design-system/empty-state';

interface CertificateStudentSidebarProps {
    student: CertificateStudentData | null;
    session: CertificateGenerationSession;
}

export const CertificateStudentSidebar = ({ student, session }: CertificateStudentSidebarProps) => {
    const { t } = useTranslation('certificateGenerationCertificateStudentSidebar');

    if (!student) {
        return (
            <SidebarContent className="p-0">
                <div className="flex h-full items-center justify-center p-6">
                    <div className="text-center">
                        <div className="mx-auto mb-3 w-fit rounded-full bg-neutral-100 p-3 text-neutral-600">
                            <User className="size-5" />
                        </div>
                        <p className="text-sm text-neutral-500">{t('selectStudentPrompt')}</p>
                    </div>
                </div>
            </SidebarContent>
        );
    }

    // Find matching CSV data for this student
    const csvData = session.uploadedCsvData?.find((row) => row.user_id === student.user_id);
    const dynamicFields = csvData
        ? Object.entries(csvData).filter(
              ([key]) => !['user_id', 'enrollment_number', 'student_name'].includes(key)
          )
        : [];

    const StudentField = ({
        icon: Icon,
        label,
        value,
        className,
    }: {
        icon: React.ComponentType<{ className?: string }>;
        label: string;
        value: string | number | undefined;
        className?: string;
    }) => (
        <div className={cn('flex items-start gap-3 rounded-lg p-3', className)}>
            <div className="mt-0.5 rounded-md bg-neutral-100 p-1.5 text-neutral-600">
                <Icon className="size-3.5" />
            </div>
            <div className="min-w-0 flex-1">
                <p className="mb-1 text-xs font-medium text-neutral-500">{label}</p>
                <p className="break-words text-sm text-neutral-700">
                    {value || t('notAvailable')}
                </p>
            </div>
        </div>
    );

    return (
        <SidebarContent className="p-0">
            <div className="flex h-full flex-col">
                {/* Header */}
                <SidebarHeader className="border-b border-neutral-200 bg-neutral-50 p-4">
                    <div className="flex items-center gap-3">
                        <div className="rounded-lg bg-neutral-100 p-2 text-neutral-600">
                            <User className="size-5" />
                        </div>
                        <div className="min-w-0 flex-1">
                            <h3 className="truncate font-semibold text-neutral-700">
                                {student.full_name}
                            </h3>
                            <p className="text-xs text-neutral-500">ID: {student.user_id}</p>
                        </div>
                    </div>
                </SidebarHeader>

                {/* Content */}
                <div className="flex-1 space-y-6 overflow-y-auto p-4">
                    {/* Basic Information */}
                    <div>
                        <h4 className="mb-3 flex items-center gap-2 text-sm font-semibold text-neutral-700">
                            <GraduationCap className="size-4" />
                            {t('basicInformation')}
                        </h4>
                        <div className="space-y-2">
                            <StudentField
                                icon={Hash}
                                label={t('enrollmentNumber')}
                                value={student.institute_enrollment_id}
                                className="bg-neutral-50"
                            />
                            <StudentField
                                icon={EnvelopeSimple}
                                label={t('email')}
                                value={student.email}
                                className="bg-neutral-50"
                            />
                            <StudentField
                                icon={Phone}
                                label={t('phoneNumber')}
                                value={student.mobile_number}
                                className="bg-neutral-50"
                            />
                            <StudentField
                                icon={Calendar}
                                label={t('packageSession')}
                                value={student.package_session_id}
                                className="bg-neutral-50"
                            />
                        </div>
                    </div>

                    {/* Dynamic Fields from CSV */}
                    {session.uploadedCsvData && (
                        <div>
                            <h4 className="mb-3 flex items-center gap-2 text-sm font-semibold text-neutral-700">
                                <FileCsv className="size-4" />
                                {t('dynamicData')}
                                {dynamicFields.length > 0 && (
                                    <span className="rounded-full bg-neutral-100 px-2 py-0.5 text-caption font-medium text-neutral-700">
                                        {t('dynamicFieldsCount', { count: dynamicFields.length })}
                                    </span>
                                )}
                            </h4>

                            {dynamicFields.length > 0 ? (
                                <div className="space-y-2">
                                    {dynamicFields.map(([key, value]) => {
                                        // Determine data type for styling
                                        const isNumber = typeof value === 'number';
                                        const isDate =
                                            typeof value === 'string' &&
                                            /^\d{4}-\d{2}-\d{2}$|^\d{2}\/\d{2}\/\d{4}$|^\d{2}-\d{2}-\d{4}$/.test(
                                                value
                                            );

                                        return (
                                            <div
                                                key={key}
                                                className="flex items-start gap-3 rounded-lg border border-neutral-200 bg-neutral-50 p-3"
                                            >
                                                <div
                                                    className={cn(
                                                        'mt-0.5 rounded-md p-1.5',
                                                        isNumber
                                                            ? 'bg-green-100'
                                                            : isDate
                                                              ? 'bg-neutral-100'
                                                              : 'bg-info-50'
                                                    )}
                                                >
                                                    <div
                                                        className={cn(
                                                            'size-3.5 rounded',
                                                            isNumber
                                                                ? 'bg-green-600'
                                                                : isDate
                                                                  ? 'bg-neutral-400'
                                                                  : 'bg-info-500'
                                                        )}
                                                    />
                                                </div>
                                                <div className="min-w-0 flex-1">
                                                    <p className="mb-1 text-xs font-medium capitalize text-neutral-900">
                                                        {key.replace(/_/g, ' ')}
                                                    </p>
                                                    <p className="break-words text-sm text-neutral-700">
                                                        {value?.toString() || t('empty')}
                                                    </p>
                                                    <p className="mt-1 text-xs text-neutral-700">
                                                        {t('typeLabel', {
                                                            type: isNumber
                                                                ? t('typeNumber')
                                                                : isDate
                                                                  ? t('typeDate')
                                                                  : t('typeText'),
                                                        })}
                                                    </p>
                                                </div>
                                            </div>
                                        );
                                    })}
                                </div>
                            ) : csvData ? (
                                <EmptyState
                                    compact
                                    title={t('noDynamicFields')}
                                />
                            ) : (
                                <EmptyState
                                    compact
                                    title={t('noCsvData')}
                                    description={t('studentNotFoundInCsv')}
                                />
                            )}
                        </div>
                    )}

                    {/* Data Summary */}
                    <div className="rounded-lg bg-neutral-50 p-4">
                        <h5 className="mb-2 text-xs font-semibold text-neutral-600">
                            {t('dataSummary')}
                        </h5>
                        <div className="space-y-1.5 text-xs">
                            <div className="flex justify-between">
                                <span className="text-neutral-500">{t('basicFields')}</span>
                                <span className="font-medium text-neutral-700">4</span>
                            </div>
                            <div className="flex justify-between">
                                <span className="text-neutral-500">{t('dynamicFields')}</span>
                                <span className="font-medium text-neutral-700">
                                    {dynamicFields.length}
                                </span>
                            </div>
                            <div className="flex justify-between">
                                <span className="text-neutral-500">{t('totalFields')}</span>
                                <span className="font-semibold text-neutral-700">
                                    {4 + dynamicFields.length}
                                </span>
                            </div>
                        </div>
                    </div>
                </div>
            </div>
        </SidebarContent>
    );
};
