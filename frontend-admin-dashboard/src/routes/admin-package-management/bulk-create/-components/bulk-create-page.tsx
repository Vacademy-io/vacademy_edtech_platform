import { useEffect, useState } from 'react';
import { Link, useNavigate } from '@tanstack/react-router';
import { MyButton } from '@/components/design-system/button';
import { PageHeader } from '@/components/design-system/page-header';
import {
    ArrowClockwise,
    CheckCircle,
    FileCsv,
    MagnifyingGlass,
} from '@phosphor-icons/react';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { DashboardLoader } from '@/components/core/dashboard-loader';
import { useBulkCreate } from '../-hooks/useBulkCreate';
import { GlobalDefaultsSection } from './global-defaults-section';
import { BulkCreateTable } from './bulk-create-table';
import { CsvImportDialog } from './csv-import-dialog';
import { PreviewDialog } from './preview-dialog';
import { createLevel, createSession } from '../-services/bulk-create-service';
import { LevelOption, SessionOption } from '../-types/bulk-create-types';
import { SimilarPackagesDialog } from './similar-packages-dialog';
import { useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import { getTerminology, getTerminologyPlural } from '@/components/common/layout-container/sidebar/utils';
import { ContentTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';

export function BulkCreatePage() {
    const navigate = useNavigate();
    const { setNavHeading } = useNavHeadingStore();
    const queryClient = useQueryClient();
    const courseTerm = getTerminology(ContentTerms.Course, SystemTerms.Course).toLowerCase();
    const coursesTerm = getTerminologyPlural(
        ContentTerms.Course,
        SystemTerms.Course
    ).toLowerCase();
    const packagesTerm = getTerminologyPlural(
        ContentTerms.Package,
        SystemTerms.Package
    ).toLowerCase();
    const pageTitle = `Create several ${coursesTerm} at once`;
    const [localLevels, setLocalLevels] = useState<LevelOption[]>([]);
    const [localSessions, setLocalSessions] = useState<SessionOption[]>([]);
    const [showCsvImport, setShowCsvImport] = useState(false);
    const [showSimilarPackages, setShowSimilarPackages] = useState(false);

    const {
        courses,
        globalDefaults,
        levels,
        sessions,
        isLoadingPaymentOptions,
        validationErrors,
        showPreview,
        isValidating,
        isSubmitting,
        dryRunResult,
        submitResult,
        addCourse,
        importCourses,
        removeCourse,
        duplicateCourse,
        updateCourse,
        updateGlobalDefaults,
        handleValidate,
        handleSubmit,
        resetForm,
        setShowPreview,
        getErrorsForCourse,
    } = useBulkCreate();

    useEffect(() => {
        setNavHeading(pageTitle);
    }, [setNavHeading, pageTitle]);

    const allLevels = [...levels, ...localLevels];
    const allSessions = [...sessions, ...localSessions];

    const handleAddLevel = async (name: string): Promise<LevelOption> => {
        try {
            const newLevel = await createLevel(name);
            setLocalLevels((prev) => [...prev, newLevel]);
            queryClient.invalidateQueries({ queryKey: ['institute-details'] });
            return newLevel;
        } catch (error) {
            toast.error('Failed to create level');
            throw error;
        }
    };

    const handleAddSession = async (name: string): Promise<SessionOption> => {
        try {
            const newSession = await createSession(name);
            setLocalSessions((prev) => [...prev, newSession]);
            queryClient.invalidateQueries({ queryKey: ['institute-details'] });
            return newSession;
        } catch (error) {
            toast.error('Failed to create session');
            throw error;
        }
    };

    const handleReset = () => {
        if (window.confirm('Clear this page? What you typed is not saved.')) {
            resetForm();
            setLocalLevels([]);
            setLocalSessions([]);
            toast.info('Page cleared');
        }
    };

    if (isLoadingPaymentOptions) {
        return (
            <div className="flex min-h-96 items-center justify-center">
                <DashboardLoader />
            </div>
        );
    }

    const hasErrors = validationErrors.length > 0;
    const courseCount = courses.length;

    return (
        <section className="animate-fadeIn flex max-w-full flex-col gap-4">
            <PageHeader
                title={pageTitle}
                description={`Set the common details once, then change only what differs for each ${courseTerm}.`}
                onBack={() => navigate({ to: '/admin-package-management' })}
                actions={
                    <>
                        <MyButton buttonType="text" scale="medium" onClick={handleReset}>
                            <ArrowClockwise size={16} />
                            Reset
                        </MyButton>
                        <MyButton
                            buttonType="secondary"
                            scale="medium"
                            onClick={() => setShowSimilarPackages(true)}
                        >
                            <MagnifyingGlass size={16} />
                            Existing {packagesTerm}
                        </MyButton>
                        <MyButton
                            buttonType="secondary"
                            scale="medium"
                            onClick={() => setShowCsvImport(true)}
                        >
                            <FileCsv size={16} />
                            Import CSV
                        </MyButton>
                    </>
                }
            />

            {/* Validation Errors Summary */}
            {hasErrors && (
                <div className="rounded-xl border border-danger-200 bg-danger-50 p-4">
                    <h2 className="text-body font-semibold text-danger-700">
                        {validationErrors.length === 1
                            ? 'One thing to fix before you can create'
                            : `${validationErrors.length} things to fix before you can create`}
                    </h2>
                    <ul className="mt-2 space-y-1 text-body text-danger-700">
                        {validationErrors.slice(0, 5).map((error, idx) => (
                            <li key={idx}>
                                Row {error.rowIndex + 1}: {error.message}
                            </li>
                        ))}
                        {validationErrors.length > 5 && (
                            <li>and {validationErrors.length - 5} more</li>
                        )}
                    </ul>
                </div>
            )}

            {/* Success Result */}
            {submitResult && submitResult.success_count > 0 && (
                <div className="flex flex-wrap items-center gap-x-3 gap-y-1 rounded-xl border border-success-200 bg-success-50 p-4 text-body">
                    <CheckCircle className="size-5 shrink-0 text-success-600" weight="fill" />
                    <p className="font-semibold text-neutral-900">
                        {submitResult.success_count}{' '}
                        {submitResult.success_count === 1 ? courseTerm : coursesTerm} created
                    </p>
                    <Link
                        to="/admin-package-management"
                        className="font-medium text-primary-500 hover:underline"
                    >
                        See all {packagesTerm}
                    </Link>
                </div>
            )}

            {/* Global Defaults Section */}
            <GlobalDefaultsSection
                globalDefaults={globalDefaults}
                levels={allLevels}
                sessions={allSessions}
                onUpdate={updateGlobalDefaults}
                onAddLevel={handleAddLevel}
                onAddSession={handleAddSession}
            />

            {/* Courses Table */}
            <div className="rounded-xl border border-neutral-200 bg-card p-4 md:p-5">
                <BulkCreateTable
                    courses={courses}
                    levels={allLevels}
                    sessions={allSessions}
                    validationErrors={validationErrors}
                    onAddCourse={addCourse}
                    onRemoveCourse={removeCourse}
                    onDuplicateCourse={duplicateCourse}
                    onUpdateCourse={updateCourse}
                    onAddLevel={handleAddLevel}
                    onAddSession={handleAddSession}
                    getErrorsForCourse={getErrorsForCourse}
                />
            </div>

            {/* Footer Actions */}
            <div className="sticky bottom-4 z-10 flex flex-wrap items-center justify-end gap-2 rounded-xl border border-neutral-200 bg-card p-3 shadow-lg">
                <span className="me-auto ps-1 text-body tabular-nums text-neutral-600">
                    {courseCount} {courseCount === 1 ? courseTerm : coursesTerm} to create
                </span>
                <MyButton buttonType="secondary" scale="medium" asChild>
                    <Link to="/admin-package-management">Cancel</Link>
                </MyButton>
                <MyButton
                    buttonType="primary"
                    scale="medium"
                    onClick={handleValidate}
                    disable={isValidating || courseCount === 0}
                >
                    {isValidating ? 'Checking…' : 'Check and create'}
                </MyButton>
            </div>

            {/* Preview Dialog */}
            <PreviewDialog
                open={showPreview}
                onOpenChange={setShowPreview}
                courses={courses}
                globalDefaults={globalDefaults}
                dryRunResult={dryRunResult}
                isSubmitting={isSubmitting}
                onConfirm={handleSubmit}
            />

            <CsvImportDialog
                open={showCsvImport}
                onOpenChange={setShowCsvImport}
                levels={allLevels}
                sessions={allSessions}
                onImport={importCourses}
            />

            <SimilarPackagesDialog
                open={showSimilarPackages}
                onOpenChange={setShowSimilarPackages}
            />
        </section>
    );
}
