import { Tabs, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { TabsContent } from '@radix-ui/react-tabs';
import { Checkbox } from '@/components/ui/checkbox';
import { StudentListTab } from './StudentListTab';
import testAccessSchema from '../-utils/add-participants-schema';
import { z } from 'zod';
import { UseFormReturn } from 'react-hook-form';
import { User, Stack } from '@phosphor-icons/react';
import { MyPagination } from '@/components/design-system/pagination';

const BATCHES_PER_PAGE = 9;
import { useParams } from '@tanstack/react-router';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { cn, convertCapitalToTitleCase } from '@/lib/utils';
import { getTerminology } from '@/components/common/layout-container/sidebar/utils';
import { ContentTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { SectionCard } from '@/components/design-system/section-card';
import { SearchField } from '@/components/design-system/search-field';

type TestAccessFormType = z.infer<typeof testAccessSchema>;

type BatchItem = {
    id: string;
    name: string;
};

interface SectionInfoInterface {
    id: string;
    name: string;
}

type BatchData = Record<string, BatchItem[]>;

export function AddingParticipantsTab({
    batches,
    form,
    totalBatches,
    selectedSection,
    setSelectedSection,
    sectionsInfo,
}: {
    batches: BatchData;
    form: UseFormReturn<TestAccessFormType>;
    totalBatches: BatchData;
    selectedSection: string;
    setSelectedSection: React.Dispatch<React.SetStateAction<string | undefined>>;
    sectionsInfo: SectionInfoInterface[];
}) {
    const { t } = useTranslation('assessmentAddingParticipantsTab');
    const [selectedTab, setSelectedTab] = useState(
        form.getValues('select_individually.checked') === true ? 'Individually' : 'Batch'
    );
    const handleChange = (value: string) => {
        setSelectedTab(value);
    };

    useEffect(() => {
        if (selectedTab === 'Batch') {
            form.setValue('select_batch.checked', true);
            form.setValue('select_individually.checked', false);
        } else {
            form.setValue('select_batch.checked', false);
            form.setValue('select_individually.checked', true);
        }
    }, [selectedTab]);

    return (
        <SectionCard
            title={t('header.title')}
            description={form.watch('open_test.checked')
                ? t('header.descriptionOpenTest')
                : t('header.description')}
        >
                <Tabs value={selectedTab} onValueChange={handleChange}>
                    <TabsList className="inline-flex h-auto w-auto items-center gap-1">
                        <TabsTrigger
                            value="Batch" className="gap-2"
                        >
                            <Stack size={16} />
                            {t('tabs.selectBatch')}
                        </TabsTrigger>
                        <TabsTrigger
                            value="Individually" className="gap-2"
                        >
                            <User size={16} />
                            {t('tabs.selectIndividually')}
                        </TabsTrigger>
                    </TabsList>
                    <TabsContent value="Batch" className="mt-6">
                        <Step3BatchList
                            batchData={batches}
                            form={form}
                            totalBatches={totalBatches}
                            selectedSection={selectedSection}
                            setSelectedSection={setSelectedSection}
                            sectionsInfo={sectionsInfo}
                        />
                    </TabsContent>
                    <TabsContent value="Individually" className="mt-6">
                        <StudentListTab form={form} />
                    </TabsContent>
                </Tabs>
            </SectionCard>
    );
}

/** The course / batch grid. Also used by the survey builder (which passes `initialSelected`). */
export const Step3BatchList = ({
    batchData,
    form,
    totalBatches,
    selectedSection,
    setSelectedSection,
    sectionsInfo,
    initialSelected,
}: {
    batchData: BatchData;
    form: UseFormReturn<TestAccessFormType>;
    totalBatches: BatchData;
    selectedSection: string;
    setSelectedSection: React.Dispatch<React.SetStateAction<string | undefined>>;
    sectionsInfo: SectionInfoInterface[];
    /** Batch ids already chosen, grouped by course name. */
    initialSelected?: Record<string, string[]>;
}) => {
    const { t } = useTranslation('assessmentAddingParticipantsTab');
    const params = useParams({ strict: false }) as { assessmentId?: string };
    const assessmentId = params.assessmentId ?? '';
    const { setValue, watch } = form;
    const [searchQuery, setSearchQuery] = useState('');
    const [currentPage, setCurrentPage] = useState(0);

    // Ensure batchDetails is initialized before using it
    const transformedBatches: Record<string, string[]> = Object.fromEntries(
        Object.entries(batchData).map(([key, value]) => [key, value.map((item) => item.id)])
    );

    // Ensure checkedState only contains string IDs
    const [checkedState, setCheckedState] = useState<Record<string, string[]>>(
        initialSelected ?? (assessmentId === 'defaultId' ? {} : transformedBatches)
    );

    watch('select_batch.batch_details');

    const handleParentToggle = (parentId: string, isChecked: boolean) => {
        setCheckedState((prev) => ({
            ...prev,
            [parentId]: isChecked ? totalBatches[parentId]?.map((item) => item.id) || [] : [],
        }));
    };

    const handleChildToggle = (parentId: string, childId: string, isChecked: boolean) => {
        setCheckedState((prev) => {
            const currentChildren = prev[parentId] || [];
            return {
                ...prev,
                [parentId]: isChecked
                    ? [...currentChildren, childId]
                    : currentChildren.filter((id) => id !== childId),
            };
        });
    };

    const isAllChildrenSelected = (parentId: string) => {
        const currentChildren = totalBatches[parentId]?.map((item) => item.id) || [];
        return (
            currentChildren.length > 0 &&
            currentChildren.every((id) => checkedState[parentId]?.includes(id))
        );
    };

    const getSelectedCount = (parentId: string) => {
        return checkedState[parentId]?.length || 0;
    };

    useEffect(() => {
        setValue('select_batch.batch_details', checkedState);
    }, [checkedState, setValue, selectedSection]);

    // Filter batches by course name or level name. When a course name matches, all
    // of its levels are shown; otherwise only the matching levels are kept.
    const normalizedQuery = searchQuery.trim().toLowerCase();
    const filteredEntries = Object.entries(totalBatches).reduce<[string, BatchItem[]][]>(
        (acc, [batchName, packages]) => {
            if (!normalizedQuery) {
                acc.push([batchName, packages]);
                return acc;
            }
            const courseMatches = batchName.toLowerCase().includes(normalizedQuery);
            if (courseMatches) {
                acc.push([batchName, packages]);
                return acc;
            }
            const matchingPackages = packages.filter((pkg) =>
                pkg.name.toLowerCase().includes(normalizedQuery)
            );
            if (matchingPackages.length > 0) {
                acc.push([batchName, matchingPackages]);
            }
            return acc;
        },
        []
    );

    // Paginate the filtered list — search spans all batches, pagination only
    // affects how many of the matching results are shown at once.
    const totalPages = Math.max(1, Math.ceil(filteredEntries.length / BATCHES_PER_PAGE));
    const safePage = Math.min(currentPage, totalPages - 1);
    const paginatedEntries = filteredEntries.slice(
        safePage * BATCHES_PER_PAGE,
        safePage * BATCHES_PER_PAGE + BATCHES_PER_PAGE
    );

    // Reset to the first page whenever the search query changes.
    useEffect(() => {
        setCurrentPage(0);
    }, [normalizedQuery]);

    return (
        <div className="flex flex-col gap-4">
            <div className="flex flex-wrap items-center justify-between gap-3">
                <div className="flex items-center gap-2">
                    <span>{getTerminology(ContentTerms.Session, SystemTerms.Session)}</span>
                    <Select value={selectedSection} onValueChange={setSelectedSection}>
                        <SelectTrigger aria-label={t('batchList.sectionPlaceholder')} className="h-9 w-48 rounded-lg border-neutral-200 bg-white text-sm font-medium">
                            <SelectValue placeholder={t('batchList.sectionPlaceholder')} />
                        </SelectTrigger>
                        <SelectContent>
                            {sectionsInfo?.map((section) => (
                                <SelectItem key={section.id} value={section.id}>
                                    {convertCapitalToTitleCase(section.name)}
                                </SelectItem>
                            ))}
                        </SelectContent>
                    </Select>
                </div>
                <SearchField
                    value={searchQuery}
                    onChange={(e) => setSearchQuery(e.target.value)}
                    placeholder={t('batchList.searchPlaceholder')}
                    onClear={() => setSearchQuery('')}
                    clearLabel={t('batchList.clearSearchAriaLabel')}
                />
            </div>
            {filteredEntries.length === 0 ? (
                <div className="flex flex-col items-center justify-center gap-2 text-center px-4 py-8 text-body text-neutral-600">
                    <span className="text-sm font-medium text-neutral-600">
                        {t('batchList.emptyState.message', { query: searchQuery })}
                    </span>
                    <button
                        type="button"
                        onClick={() => setSearchQuery('')}
                        className="text-sm font-semibold text-primary-500 hover:text-primary-600 focus:outline-none"
                    >
                        {t('batchList.emptyState.clearSearch')}
                    </button>
                </div>
            ) : (
                <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-3">
                    {paginatedEntries.map(([batchName, packages]) => {
                    const selectedCount = getSelectedCount(batchName);
                    const totalCount = packages.length;
                    const allSelected = isAllChildrenSelected(batchName);
                    return (
                        <div
                            key={batchName}
                            className={cn(
                                'flex flex-col gap-3 rounded-xl border p-4 transition-all',
                                allSelected
                                    ? 'border-primary-500 ring-1 ring-inset ring-primary-500'
                                    : selectedCount > 0
                                      ? 'border-primary-200 bg-white shadow-sm'
                                      : 'border-neutral-200 bg-white hover:border-primary-200'
                            )}
                        >
                            <label className="flex cursor-pointer items-center justify-between gap-2">
                                <div className="flex items-center gap-2">
                                    <Checkbox
                                        checked={allSelected}
                                        onCheckedChange={(isChecked) =>
                                            handleParentToggle(batchName, !!isChecked)
                                        }
                                    />
                                    <span className="text-sm font-semibold text-neutral-800">
                                        {batchName}
                                    </span>
                                </div>
                                {selectedCount > 0 && (
                                    <span className="rounded-full bg-neutral-100 px-2 py-0.5 text-caption font-medium text-neutral-700">
                                        {selectedCount}/{totalCount}
                                    </span>
                                )}
                            </label>
                            {packages.length > 0 && (
                                <div className="flex flex-col gap-2 border-t border-neutral-100 pt-3">
                                    {packages.map((pkg) => {
                                        const checked =
                                            checkedState[batchName]?.includes(pkg.id) ?? false;
                                        return (
                                            <label
                                                key={pkg.id}
                                                className="flex cursor-pointer items-center gap-2 rounded-md px-1 py-1 transition-colors hover:bg-neutral-50"
                                            >
                                                <Checkbox
                                                    checked={checked}
                                                    onCheckedChange={(isChecked) =>
                                                        handleChildToggle(
                                                            batchName,
                                                            pkg.id,
                                                            !!isChecked
                                                        )
                                                    }
                                                />
                                                <span className="text-sm text-neutral-600">
                                                    {pkg.name}
                                                </span>
                                            </label>
                                        );
                                    })}
                                </div>
                            )}
                        </div>
                    );
                    })}
                </div>
            )}
            {totalPages > 1 && (
                <MyPagination
                    currentPage={safePage}
                    totalPages={totalPages}
                    onPageChange={setCurrentPage}
                />
            )}
        </div>
    );
};
