import { useState, useEffect } from 'react';
import { useTranslation } from 'react-i18next';
import { useSearch } from '@tanstack/react-router';
import { Route } from '../index';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { DashboardLoader } from '@/components/core/dashboard-loader';
import { SmartErrorPage } from '@/components/core/SmartErrorPage';
import { CertificateGenerationSession } from '@/types/certificate/certificate-types';
import { StudentDataStep } from './student-data-step/student-data-step';
import { PdfAnnotationStep } from './pdf-annotation-step/pdf-annotation-step';
import { SettingsQuickAccessButton } from '@/components/settings/quick-access/SettingsQuickAccessButton';
import { SettingsTabs } from '@/routes/settings/-constants/terms';
import { useRouter } from '@tanstack/react-router';
import { fetchStudentDetailsByIds } from '../-services/getStudentsByIds';
import { RoleTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { getTerminology } from '@/components/common/layout-container/sidebar/utils';
import { PageHeader } from '@/components/design-system/page-header';
import { Segmented } from '@/components/design-system/segmented';

export const CertificateStudentDataSection = () => {
    console.log('🚀 CertificateStudentDataSection component initializing');

    const { t } = useTranslation('certificateGenerationCertificateStudentDataSection');
    const { setNavHeading } = useNavHeadingStore();
    const search = useSearch({ from: Route.id });
    const router = useRouter();

    console.log('🔍 Hooks initialized, search object:', search);

    const [isLoading, setIsLoading] = useState(true);
    const [error, setError] = useState<string | null>(null);
    const [session, setSession] = useState<CertificateGenerationSession>({
        selectedStudents: [],
        currentStep: 'student_data',
    });

    useEffect(() => {
        setNavHeading(t('certificateGeneration'));
    }, [setNavHeading, t]);

    useEffect(() => {
        const loadSelectedStudents = async () => {
            try {
                if (!search.students) {
                    setError('No students selected for certificate generation');
                    setIsLoading(false);
                    return;
                }

                let studentIds: string[];

                // Handle both cases: already parsed array or string that needs parsing
                if (Array.isArray(search.students)) {
                    studentIds = search.students;
                } else if (typeof search.students === 'string') {
                    const decodedStudents = decodeURIComponent(search.students);
                    studentIds = JSON.parse(decodedStudents);
                } else {
                    throw new Error('Invalid students parameter type');
                }

                if (!Array.isArray(studentIds)) {
                    throw new Error('Student IDs is not an array');
                }

                // Fetch real student data from API using studentIds
                const realStudents = await fetchStudentDetailsByIds(studentIds);

                setSession((prev) => ({
                    ...prev,
                    selectedStudents: realStudents,
                }));

                setIsLoading(false);
            } catch (err) {
                console.error('❌ Error in loadSelectedStudents:', err);
                console.error('❌ Error details:', {
                    message: err instanceof Error ? err.message : 'Unknown error',
                    stack: err instanceof Error ? err.stack : undefined,
                    searchStudents: search.students,
                });
                setError(
                    `Failed to load student data: ${err instanceof Error ? err.message : 'Unknown error'}`
                );
                setIsLoading(false);
            }
        };

        loadSelectedStudents();
    }, [search.students]);

    const handleStepChange = (step: CertificateGenerationSession['currentStep']) => {
        setSession((prev) => ({ ...prev, currentStep: step }));
    };

    const handleSessionUpdate = (updates: Partial<CertificateGenerationSession>) => {
        setSession((prev) => ({ ...prev, ...updates }));
    };

    if (isLoading) {
        return <DashboardLoader />;
    }

    if (error) {
        return <SmartErrorPage />;
    }

    try {
        return (
            <section className="flex max-w-full flex-col gap-6">
                <PageHeader
                    title={t('certificateGeneration')}
                    description={t('studentsSelected', {
                        count: session.selectedStudents.length,
                        term: getTerminology(
                            RoleTerms.Learner,
                            SystemTerms.Learner
                        ).toLocaleLowerCase(),
                    })}
                    onBack={() => router.navigate({ to: '/manage-students/students-list' })}
                    actions={
                        <SettingsQuickAccessButton
                            settingsKey={SettingsTabs.Certificates}
                            label={t('certificateSettings')}
                        />
                    }
                />

                <Segmented
                    asTabs
                    value={session.currentStep}
                    onChange={handleStepChange}
                    options={[
                        { value: 'student_data', label: t('steps.studentData') },
                        { value: 'pdf_annotation', label: t('steps.pdfAnnotation') },
                    ]}
                />

                {/* Step Content */}
                <div className="min-h-[600px]">
                    {session.currentStep === 'student_data' && (
                        <StudentDataStep
                            session={session}
                            onSessionUpdate={handleSessionUpdate}
                            onNextStep={() => handleStepChange('pdf_annotation')}
                        />
                    )}
                    {session.currentStep === 'pdf_annotation' && (
                        <PdfAnnotationStep
                            session={session}
                            onSessionUpdate={handleSessionUpdate}
                            onPrevStep={() => handleStepChange('student_data')}
                        />
                    )}
                </div>
            </section>
        );
    } catch (renderError) {
        console.error('❌ Error rendering main component:', renderError);
        return <SmartErrorPage />;
    }
};
