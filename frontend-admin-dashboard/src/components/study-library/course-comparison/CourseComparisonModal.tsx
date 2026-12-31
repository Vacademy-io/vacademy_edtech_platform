import React, { useState, useEffect, useCallback } from 'react';
import {
    Dialog,
    DialogContent,
    DialogDescription,
    DialogFooter,
    DialogHeader,
    DialogTitle,
} from '@/components/ui/dialog';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { Segmented } from '@/components/design-system/segmented';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';
import { StatusPill, type StatusTone } from '@/components/design-system/status-chips';
import { ErrorState } from '@/components/design-system/empty-state';
import { toast } from 'sonner';
import { useMutation } from '@tanstack/react-query';
import { useNavigate } from '@tanstack/react-router';
import {
    isCourseApprovalRequired,
    publishCourse,
    submitForReview,
} from '@/routes/study-library/courses/-services/approval-services';
import { MyButton } from '@/components/design-system/button';
import {
    ChangeType,
    CourseComparisonResult,
    ComparisonItem,
    PackageSession,
} from '@/types/study-library/course-comparison';
import {
    compareCourses,
    compareCoursesDirectly, // Added new direct approach
    getPackageSessionsForCourse,
} from '@/services/study-library/course-comparison';
import { DashboardLoader } from '@/components/core/dashboard-loader';
import {
    getTerminology,
    getTerminologyPlural,
} from '@/components/common/layout-container/sidebar/utils';
import { ContentTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';

interface CourseComparisonModalProps {
    isOpen: boolean;
    onClose: () => void;
    currentCourseId: string;
    originalCourseId: string | null;
    subjectId: string;
    defaultPackageSessionId?: string;
    chapterId?: string;
}

const CHANGE: Record<ChangeType, { tone: StatusTone; word: string }> = {
    added: { tone: 'success', word: 'Added' },
    deleted: { tone: 'danger', word: 'Deleted' },
    updated: { tone: 'info', word: 'Updated' },
    unchanged: { tone: 'neutral', word: 'Unchanged' },
};

/** What changed in one kind of content, a line each. */
const ChangeList = ({ items, kind }: { items: ComparisonItem[]; kind: string }) =>
    items.length === 0 ? (
        <p className="py-6 text-center text-body text-neutral-600">No {kind} to compare</p>
    ) : (
        <ul className="max-h-80 divide-y divide-neutral-100 overflow-auto rounded-xl border border-neutral-200 bg-card">
            {items.map((item) => {
                const change = CHANGE[item.changeType] ?? CHANGE.unchanged;
                return (
                    <li
                        key={item.id}
                        className="flex items-center justify-between gap-3 px-4 py-2.5"
                    >
                        <span
                            className="min-w-0 truncate text-body text-neutral-900"
                            title={item.name}
                        >
                            {item.name}
                        </span>
                        <StatusPill tone={change.tone}>{change.word}</StatusPill>
                    </li>
                );
            })}
        </ul>
    );

type ContentKind = 'modules' | 'chapters' | 'slides';

export const CourseComparisonModal: React.FC<CourseComparisonModalProps> = ({
    isOpen,
    onClose,
    currentCourseId,
    originalCourseId,
    subjectId,
    defaultPackageSessionId,
    chapterId,
}) => {
    const courseTerm = getTerminology(ContentTerms.Course, SystemTerms.Course);
    const coursesLower = getTerminologyPlural(
        ContentTerms.Course,
        SystemTerms.Course
    ).toLocaleLowerCase();
    const [packageSessions, setPackageSessions] = useState<PackageSession[]>([]);
    const [selectedPackageSession, setSelectedPackageSession] = useState<string>(
        defaultPackageSessionId || ''
    );

    // Debug state changes
    useEffect(() => {
        console.log('🔄 selectedPackageSession state changed to:', selectedPackageSession);
    }, [selectedPackageSession]);

    // Debug initial values
    useEffect(() => {
        console.log('🔄 Modal mounted with initial values:', {
            defaultPackageSessionId,
            selectedPackageSession,
            currentCourseId,
            originalCourseId,
            subjectId,
            chapterId,
        });
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, []); // Empty dependency array to run only on mount

    // TEST: Fetch slides directly using the working API
    useEffect(() => {
        const testFetchSlides = async () => {
            if (chapterId) {
                try {
                    console.log('🧪 TEST: Fetching slides directly for chapterId:', chapterId);

                    // Import authenticatedAxiosInstance dynamically
                    const { default: authenticatedAxiosInstance } = await import(
                        '@/lib/auth/axiosInstance'
                    );
                    const { GET_SLIDES } = await import('@/constants/urls');

                    const response = await authenticatedAxiosInstance.get(
                        `${GET_SLIDES}?chapterId=${chapterId}`
                    );

                    console.log('🧪 TEST: Direct slides API response:', {
                        status: response.status,
                        slidesCount: Array.isArray(response.data)
                            ? response.data.length
                            : 'not array',
                        slides: response.data,
                    });
                } catch (error) {
                    console.error('🧪 TEST: Error fetching slides directly:', error);
                }
            }
        };

        if (isOpen && chapterId) {
            testFetchSlides();
        }
    }, [isOpen, chapterId]);
    const [comparisonResult, setComparisonResult] = useState<CourseComparisonResult | null>(null);
    const [isLoading, setIsLoading] = useState(false);
    const [error, setError] = useState<string | null>(null);

    const navigate = useNavigate();

    // Role toggle: off (default) publishes the draft directly; on routes it
    // through Submit for Review -> admin approval.
    const requireApproval = isCourseApprovalRequired();

    // Send for approval / direct publish mutation
    const submitMutation = useMutation({
        mutationFn: (courseId: string) =>
            requireApproval ? submitForReview(courseId) : publishCourse(courseId),
        onSuccess: () => {
            toast.success(
                requireApproval ? `${courseTerm} submitted for review` : `${courseTerm} published`
            );
            // Land on the tab where the course now shows up
            navigate({
                to: '/study-library/courses',
                search: { selectedTab: requireApproval ? 'CourseInReview' : 'AuthoredCourses' },
            });
            // Close the modal
            onClose();
        },
        onError: (error: Error) => {
            toast.error(
                error.message ||
                    (requireApproval
                        ? `Failed to submit ${courseTerm.toLocaleLowerCase()} for review`
                        : `Failed to publish ${courseTerm.toLocaleLowerCase()}`)
            );
        },
    });

    const handleSubmitForApproval = () => {
        submitMutation.mutate(currentCourseId);
    };

    const fetchPackageSessions = useCallback(async () => {
        try {
            console.log('🔄 fetchPackageSessions called for courseId:', currentCourseId);
            const sessions = await getPackageSessionsForCourse(currentCourseId, subjectId);
            console.log('📊 Got sessions:', sessions);
            setPackageSessions(sessions);

            if (sessions.length === 1) {
                const sessionId = sessions[0]?.id || '';
                console.log('🎯 Setting selectedPackageSession to:', sessionId);

                setSelectedPackageSession(sessionId);
            } else if (defaultPackageSessionId) {
                console.log(
                    '🎯 Setting selectedPackageSession to default:',
                    defaultPackageSessionId
                );
                setSelectedPackageSession(defaultPackageSessionId);
            } else {
                console.log('❌ No session found to set as selected');
            }
        } catch (error) {
            console.error('Failed to fetch package sessions:', error);
            toast.error('Failed to load package sessions');
        }
    }, [currentCourseId, defaultPackageSessionId, subjectId]);

    const fetchComparison = useCallback(async () => {
        console.log('🔄 fetchComparison called with:', {
            selectedPackageSession,
            currentCourseId,
            originalCourseId,
            subjectId,
        });

        if (!selectedPackageSession) {
            console.log('❌ No selectedPackageSession, skipping comparison');
            return;
        }

        console.log('✅ Starting comparison...');
        setIsLoading(true);
        setError(null);

        try {
            // Use direct approach if chapterId is available, otherwise use modules approach
            if (chapterId) {
                console.log('🚀 Using DIRECT comparison approach with chapterId:', chapterId);
                const result = await compareCoursesDirectly(
                    currentCourseId,
                    originalCourseId, // This can be null for new courses
                    chapterId
                );
                console.log('✅ DIRECT comparison completed:', result);
                setComparisonResult(result);
            } else {
                console.log('🔄 Using MODULES comparison approach (fallback)');
                const result = await compareCourses(
                    currentCourseId,
                    originalCourseId, // This can be null for new courses
                    subjectId,
                    selectedPackageSession
                );
                console.log('✅ MODULES comparison completed:', result);
                setComparisonResult(result);
            }
        } catch (error) {
            console.error('Failed to compare courses:', error);
            setError(`Failed to compare ${coursesLower}. Please try again.`);
            toast.error(`Failed to compare ${coursesLower}`);
        } finally {
            setIsLoading(false);
        }
    }, [currentCourseId, originalCourseId, subjectId, selectedPackageSession, chapterId]);

    const handleClose = () => {
        setComparisonResult(null);
        setError(null);
        onClose();
    };

    // Fetch package sessions on modal open
    useEffect(() => {
        if (isOpen && currentCourseId) {
            fetchPackageSessions();
        }
    }, [isOpen, currentCourseId, fetchPackageSessions]);

    // Fetch comparison when package session is selected
    useEffect(() => {
        console.log('🔄 useEffect triggered for selectedPackageSession:', selectedPackageSession);
        if (selectedPackageSession) {
            console.log('✅ Calling fetchComparison from useEffect');
            fetchComparison();
        } else {
            console.log('❌ No selectedPackageSession in useEffect');
        }
    }, [selectedPackageSession, fetchComparison]);

    // Alternative trigger: when modal is open and we have sessions
    useEffect(() => {
        console.log('🔄 Alternative trigger useEffect:', {
            isOpen,
            hasPackageSessions: packageSessions.length > 0,
            selectedPackageSession,
            comparisonResult: !!comparisonResult,
        });

        if (
            isOpen &&
            packageSessions.length > 0 &&
            selectedPackageSession &&
            !comparisonResult &&
            !isLoading
        ) {
            console.log('🚀 Alternative trigger: calling fetchComparison');
            fetchComparison();
        }
    }, [
        isOpen,
        packageSessions,
        selectedPackageSession,
        comparisonResult,
        isLoading,
        fetchComparison,
    ]);

    // For new courses (no original course ID), we still want to show all content as "added"
    const isNewCourse = !originalCourseId;
    const canSend = isNewCourse && !!comparisonResult && comparisonResult.summary.totalAdded > 0;
    const [kind, setKind] = useState<ContentKind>('slides');
    const kindNames: Record<ContentKind, string> = {
        modules: getTerminologyPlural(ContentTerms.Modules, SystemTerms.Modules),
        chapters: getTerminologyPlural(ContentTerms.Chapters, SystemTerms.Chapters),
        slides: getTerminologyPlural(ContentTerms.Slides, SystemTerms.Slides),
    };

    return (
        <Dialog open={isOpen} onOpenChange={handleClose}>
            <DialogContent className="flex max-h-dialog-tall max-w-3xl flex-col p-0">
                <DialogHeader className="shrink-0 border-b border-neutral-200 px-6 py-4">
                    <DialogTitle>
                        {isNewCourse
                            ? `What is in this ${courseTerm.toLocaleLowerCase()}`
                            : 'Preview changes'}
                    </DialogTitle>
                    <DialogDescription>
                        {isNewCourse
                            ? requireApproval
                                ? 'Check the content before you send it for approval'
                                : 'Check the content before you publish it'
                            : `Your draft next to the published ${courseTerm.toLocaleLowerCase()}`}
                    </DialogDescription>
                </DialogHeader>

                <div className="flex min-h-0 flex-1 flex-col gap-4 overflow-y-auto px-6 py-4">
                    {packageSessions.length > 1 && (
                        <div className="flex flex-col gap-1.5">
                            <span className="text-body font-medium text-neutral-800">Batch</span>
                            <Select
                                value={selectedPackageSession}
                                onValueChange={setSelectedPackageSession}
                            >
                                <SelectTrigger aria-label="Batch">
                                    <SelectValue placeholder="Choose a batch" />
                                </SelectTrigger>
                                <SelectContent>
                                    {packageSessions.map((session) => (
                                        <SelectItem key={session.id} value={session.id}>
                                            {session.name}
                                        </SelectItem>
                                    ))}
                                </SelectContent>
                            </Select>
                        </div>
                    )}

                    {isLoading && (
                        <div className="flex flex-col items-center gap-3 py-10">
                            <DashboardLoader size={32} />
                            <p className="text-body text-neutral-600">Comparing {coursesLower}…</p>
                        </div>
                    )}

                    {error && <ErrorState title={error} />}

                    {comparisonResult && !isLoading && (
                        <>
                            {isNewCourse ? (
                                <StatStrip columns={2}>
                                    <Stat
                                        label="Items in it"
                                        value={comparisonResult.summary.totalAdded}
                                    />
                                    <Stat
                                        label={kindNames.slides}
                                        value={comparisonResult.slides.length}
                                    />
                                </StatStrip>
                            ) : (
                                <StatStrip columns={4}>
                                    <Stat
                                        label="Added"
                                        value={comparisonResult.summary.totalAdded}
                                    />
                                    <Stat
                                        label="Updated"
                                        value={comparisonResult.summary.totalUpdated}
                                    />
                                    <Stat
                                        label="Deleted"
                                        value={comparisonResult.summary.totalDeleted}
                                        tone="danger"
                                    />
                                    <Stat
                                        label="Unchanged"
                                        value={comparisonResult.summary.totalUnchanged}
                                    />
                                </StatStrip>
                            )}

                            <Segmented
                                asTabs
                                label="Kind of content"
                                value={kind}
                                onChange={setKind}
                                options={(['modules', 'chapters', 'slides'] as const).map(
                                    (value) => ({
                                        value,
                                        label: kindNames[value],
                                        count: comparisonResult[value].length,
                                    })
                                )}
                            />
                            <ChangeList
                                items={comparisonResult[kind]}
                                kind={kindNames[kind].toLocaleLowerCase()}
                            />
                        </>
                    )}
                </div>

                {canSend && (
                    <DialogFooter className="shrink-0 border-t border-neutral-200 px-6 py-3">
                        <MyButton buttonType="secondary" onClick={handleClose}>
                            Close
                        </MyButton>
                        <MyButton
                            buttonType="primary"
                            onClick={handleSubmitForApproval}
                            disabled={submitMutation.isPending || isLoading}
                        >
                            {submitMutation.isPending
                                ? requireApproval
                                    ? 'Sending…'
                                    : 'Publishing…'
                                : requireApproval
                                  ? 'Send for approval'
                                  : 'Publish'}
                        </MyButton>
                    </DialogFooter>
                )}
            </DialogContent>
        </Dialog>
    );
};
