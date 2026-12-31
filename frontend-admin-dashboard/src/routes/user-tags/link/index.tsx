import { createFileRoute } from '@tanstack/react-router';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { useEffect, useState } from 'react';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import {
    downloadCsvTemplate,
    addUsersToTagByName,
    uploadCsvForTagName,
    buildFailedCasesCsv,
    type BulkResult,
} from '@/services/tag-management';
import { toast } from 'sonner';
import { SectionCard } from '@/components/design-system/section-card';
import { PageHeader } from '@/components/design-system/page-header';
import { MyButton } from '@/components/design-system/button';
import { X } from '@phosphor-icons/react';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';

export const Route = createFileRoute('/user-tags/link/')({
    component: () => (
        <LayoutContainer>
            <RouteComponent />
        </LayoutContainer>
    ),
});

function parseTokens(input: string): string[] {
    return input
        .split(/\r?\n|,|\s+/g)
        .map((s) => s.trim())
        .filter(Boolean);
}

/** The picked ids or tags, each with a cross to take it out again. */
function Tokens({ items, onRemove }: { items: string[]; onRemove: (index: number) => void }) {
    if (items.length === 0) return null;
    return (
        <div className="flex flex-wrap gap-1.5 pt-1">
            {items.map((item, index) => (
                <span
                    key={`${item}-${index}`}
                    className="inline-flex items-center gap-1 rounded-md bg-neutral-100 py-0.5 pe-1 ps-2 text-caption text-neutral-800"
                >
                    {item}
                    <button
                        type="button"
                        className="rounded p-0.5 text-neutral-500 transition-colors hover:bg-neutral-200 hover:text-neutral-800"
                        onClick={() => onRemove(index)}
                        aria-label={`Remove ${item}`}
                    >
                        <X size={12} />
                    </button>
                </span>
            ))}
        </div>
    );
}

function RouteComponent() {
    const { setNavHeading } = useNavHeadingStore();
    const [userIds, setUserIds] = useState<string[]>([]);
    const [userInput, setUserInput] = useState('');
    const [tagNames, setTagNames] = useState<string[]>([]);
    const [tagInput, setTagInput] = useState('');
    const [isSubmitting, setIsSubmitting] = useState(false);
    const [csvTagName, setCsvTagName] = useState('');
    const [csvFile, setCsvFile] = useState<File | null>(null);
    const [lastResult, setLastResult] = useState<BulkResult | null>(null);

    useEffect(() => {
        setNavHeading('User tags');
    }, [setNavHeading]);

    const addUserTokensFromString = (value: string) => {
        const tokens = parseTokens(value);
        if (tokens.length === 0) return;
        setUserIds((prev) => Array.from(new Set([...prev, ...tokens])));
    };
    const addTagTokensFromString = (value: string) => {
        const tokens = parseTokens(value);
        if (tokens.length === 0) return;
        setTagNames((prev) => Array.from(new Set([...prev, ...tokens])));
    };

    const onUserKeyDown: React.KeyboardEventHandler<HTMLInputElement> = (e) => {
        if (e.key === 'Enter' || e.key === ',') {
            e.preventDefault();
            addUserTokensFromString(userInput);
            setUserInput('');
        }
    };
    const onTagKeyDown: React.KeyboardEventHandler<HTMLInputElement> = (e) => {
        if (e.key === 'Enter' || e.key === ',') {
            e.preventDefault();
            addTagTokensFromString(tagInput);
            setTagInput('');
        }
    };
    const onUserPaste: React.ClipboardEventHandler<HTMLInputElement> = (e) => {
        const text = e.clipboardData.getData('text');
        if (text) {
            e.preventDefault();
            addUserTokensFromString(text);
        }
    };
    const onTagPaste: React.ClipboardEventHandler<HTMLInputElement> = (e) => {
        const text = e.clipboardData.getData('text');
        if (text) {
            e.preventDefault();
            addTagTokensFromString(text);
        }
    };
    const removeUserAt = (idx: number) => {
        setUserIds((prev) => prev.filter((_, i) => i !== idx));
    };
    const removeTagAt = (idx: number) => {
        setTagNames((prev) => prev.filter((_, i) => i !== idx));
    };

    const onSubmit = async () => {
        if (userIds.length === 0 || tagNames.length === 0) {
            toast.error('Please provide at least one user id and one tag name');
            return;
        }
        setIsSubmitting(true);
        try {
            const aggregate: BulkResult = {
                totalProcessed: 0,
                successCount: 0,
                skipCount: 0,
                errorCount: 0,
                errors: [],
                userErrors: {},
                autoCreatedTags: [],
            };
            for (const tagName of tagNames) {
                const res = await addUsersToTagByName(tagName, userIds);
                aggregate.totalProcessed += res.totalProcessed;
                aggregate.successCount += res.successCount;
                aggregate.skipCount += res.skipCount;
                aggregate.errorCount += res.errorCount;
                if (res.errors?.length) aggregate.errors!.push(...res.errors);
                if (res.userErrors) {
                    aggregate.userErrors = { ...(aggregate.userErrors || {}), ...res.userErrors };
                }
                if (res.autoCreatedTags?.length) {
                    aggregate.autoCreatedTags!.push(...res.autoCreatedTags);
                }
            }
            setLastResult(aggregate);
            if (aggregate.errorCount === 0) {
                toast.success(
                    `Tags linked. Success: ${aggregate.successCount}, Skipped: ${aggregate.skipCount}`
                );
            } else {
                toast.warning(
                    `Completed with errors. Success: ${aggregate.successCount}, Errors: ${aggregate.errorCount}`
                );
            }
        } catch (e: unknown) {
            const msg = e instanceof Error ? e.message : 'Failed to add tags';
            toast.error(msg);
        } finally {
            setIsSubmitting(false);
        }
    };

    const onDownloadTemplate = async () => {
        try {
            const blob = await downloadCsvTemplate();
            const url = URL.createObjectURL(blob);
            const a = document.createElement('a');
            a.href = url;
            a.download = 'user_tags_template.csv';
            a.click();
            URL.revokeObjectURL(url);
        } catch (e: unknown) {
            const msg = e instanceof Error ? e.message : 'Failed to download template';
            toast.error(msg);
        }
    };

    const onUploadCsv = async () => {
        if (!csvTagName || !csvFile) {
            toast.error('Please provide a tag name and select a CSV file');
            return;
        }
        setIsSubmitting(true);
        try {
            const res = await uploadCsvForTagName(csvTagName, csvFile);
            setLastResult(res);
            if (res.errorCount === 0)
                toast.success(`Processed ${res.totalProcessed}. Success ${res.successCount}.`);
            else
                toast.warning(
                    `Processed with errors. Success ${res.successCount}, Errors ${res.errorCount}.`
                );
        } catch (e: unknown) {
            const msg = e instanceof Error ? e.message : 'CSV upload failed';
            toast.error(msg);
        } finally {
            setIsSubmitting(false);
        }
    };

    const downloadFailedCases = () => {
        const blob = buildFailedCasesCsv(lastResult?.userErrors);
        if (!blob) {
            toast.info('No failed cases to download');
            return;
        }
        const url = URL.createObjectURL(blob);
        const a = document.createElement('a');
        a.href = url;
        a.download = 'failed_user_tags.csv';
        a.click();
        URL.revokeObjectURL(url);
    };

    return (
        <div className="space-y-5">
            <PageHeader
                title="Tag people"
                description="Put one or more tags on several people at once."
            />
            <SectionCard bodyClassName="space-y-5">
                <div className="grid grid-cols-1 gap-5 md:grid-cols-2">
                    <div className="space-y-1.5">
                        <Label htmlFor="tag-people-users">User IDs</Label>
                        <Input
                            id="tag-people-users"
                            placeholder="Type an ID and press Enter"
                            value={userInput}
                            onChange={(e) => setUserInput(e.target.value)}
                            onKeyDown={onUserKeyDown}
                            onPaste={onUserPaste}
                        />
                        <p className="text-caption text-neutral-500">
                            You can paste a whole list. The same ID is only counted once.
                        </p>
                        <Tokens items={userIds} onRemove={removeUserAt} />
                    </div>
                    <div className="space-y-1.5">
                        <Label htmlFor="tag-people-tags">Tags</Label>
                        <Input
                            id="tag-people-tags"
                            placeholder="Type a tag and press Enter"
                            value={tagInput}
                            onChange={(e) => setTagInput(e.target.value)}
                            onKeyDown={onTagKeyDown}
                            onPaste={onTagPaste}
                        />
                        <p className="text-caption text-neutral-500">
                            A tag that does not exist yet is created.
                        </p>
                        <Tokens items={tagNames} onRemove={removeTagAt} />
                    </div>
                </div>
                <div className="flex flex-wrap items-center gap-2">
                    <MyButton type="button" disable={isSubmitting} onClick={onSubmit}>
                        {isSubmitting
                            ? 'Adding tags…'
                            : userIds.length > 0
                              ? `Tag ${userIds.length} ${userIds.length === 1 ? 'person' : 'people'}`
                              : 'Add tags'}
                    </MyButton>
                    <MyButton
                        type="button"
                        buttonType="text"
                        onClick={() => {
                            setUserIds([]);
                            setUserInput('');
                            setTagNames([]);
                            setTagInput('');
                            setLastResult(null);
                        }}
                    >
                        Clear
                    </MyButton>
                </div>
            </SectionCard>

            <SectionCard
                title="From a file"
                description="Add one tag to everyone in a CSV file. The file needs a user_id column."
                actions={
                    <MyButton
                        type="button"
                        buttonType="text"
                        scale="small"
                        onClick={onDownloadTemplate}
                    >
                        Download a sample file
                    </MyButton>
                }
            >
                <div className="flex flex-wrap items-end gap-3">
                    <div className="w-full space-y-1.5 sm:w-64">
                        <Label htmlFor="tag-csv-name">Tag</Label>
                        <Input
                            id="tag-csv-name"
                            value={csvTagName}
                            onChange={(e) => setCsvTagName(e.target.value)}
                        />
                    </div>
                    <div className="w-full space-y-1.5 sm:w-72">
                        <Label htmlFor="tag-csv-file">CSV file</Label>
                        <Input
                            id="tag-csv-file"
                            type="file"
                            accept=".csv"
                            onChange={(e) => setCsvFile(e.target.files?.[0] || null)}
                        />
                    </div>
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        disable={isSubmitting}
                        onClick={onUploadCsv}
                    >
                        {isSubmitting ? 'Uploading…' : 'Upload'}
                    </MyButton>
                </div>
            </SectionCard>

            {lastResult && (
                <SectionCard
                    title="Result"
                    actions={
                        lastResult.errorCount > 0 && (
                            <MyButton
                                type="button"
                                buttonType="secondary"
                                scale="small"
                                onClick={downloadFailedCases}
                            >
                                Download the failed rows
                            </MyButton>
                        )
                    }
                    bodyClassName="space-y-3"
                >
                    <StatStrip>
                        <Stat label="Rows read" value={lastResult.totalProcessed} />
                        <Stat label="Tagged" value={lastResult.successCount} />
                        <Stat label="Already had the tag" value={lastResult.skipCount} />
                        <Stat
                            label="Failed"
                            value={lastResult.errorCount}
                            tone={lastResult.errorCount > 0 ? 'danger' : undefined}
                        />
                    </StatStrip>
                    {lastResult.autoCreatedTags && lastResult.autoCreatedTags.length > 0 && (
                        <p className="text-body text-neutral-600">
                            New tags: {lastResult.autoCreatedTags.map((t) => t.tagName).join(', ')}
                        </p>
                    )}
                </SectionCard>
            )}
        </div>
    );
}
