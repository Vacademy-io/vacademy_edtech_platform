import { useMemo } from 'react';
import { useTranslation } from 'react-i18next';
// Adjust path based on your project structure
import {
    Table,
    TableBody,
    TableCell,
    TableHead,
    TableHeader,
    TableRow,
} from '@/components/ui/table'; // Adjust path
import { Badge } from '@/components/ui/badge'; // Adjust path
import { Button } from '@/components/ui/button'; // Adjust path
import { DownloadSimple } from '@phosphor-icons/react'; // Added MoreVertical and Eye icons
import { AIFormatDate, getAIIconByMimeType } from '../../-utils/helper';
import ExtractQuestionsComponent from './ExtractQuestionsComponent';
import TopicWiseQuestionsComponent from './TopicWiseQuestionsComponent';
import GenerateQuestionsFromAudio from './GenerateQuestionsFromAudio';
import EvaluateLectureComponent from './EvaluateLectureComponent';
import GenerateQuestionsComponent from './GenerateQuestionsComponent';
import { SectionCard } from '@/components/design-system/section-card';
import { EmptyState } from '@/components/design-system/empty-state';

// --- Type Definitions ---
interface FileDetail {
    id: string;
    url: string;
    file_name: string;
    file_type: string;
    created_on: string; // ISO date string
    // Optional fields from API, present in the example:
    source?: string;
    source_id?: string;
    expiry?: string;
    width?: number;
    height?: number;
    updated_on?: string;
}
interface TaskStatus {
    id: string; // ID of the task status object
    // Other task-specific fields from API example
    task_name?: string;
    institute_id?: string;
    status?: string;
    result_json?: string; // Can be a complex JSON string
    input_id?: string;
    input_type?: string;
    created_at?: string; // Task creation/update time
    updated_at?: string; // Task creation/update time
    parent_id?: string | null;
    file_detail: FileDetail | null; // The file associated with this task status
}
interface ResourceFilesPageProps {
    apiResponse: TaskStatus[]; // The array of task status objects from your API
}

// --- React Component ---
export function ResourcesCard({ apiResponse }: ResourceFilesPageProps) {
    const { t } = useTranslation('aiCenterResourcesCard');
    const { t: tHelper } = useTranslation('aiCenterHelper');
    const processedFiles = useMemo(() => {
        const uniqueFilesMap = new Map<string, TaskStatus>();
        apiResponse.forEach((task) => {
            // Ensure task and file_detail exist and have a valid id and other critical fields
            if (
                task &&
                task.file_detail &&
                task.file_detail.id &&
                task.file_detail.url &&
                task.file_detail.created_on
            ) {
                if (!uniqueFilesMap.has(task.id)) {
                    uniqueFilesMap.set(task.id, task);
                }
            }
        });
        const uniqueFilesArray = Array.from(uniqueFilesMap.values());
        // Sort by file_detail.created_on in descending order
        uniqueFilesArray.sort((fileA, fileB) => {
            const dateA = fileA.file_detail?.created_on
                ? new Date(fileA.file_detail.created_on).getTime()
                : 0;
            const dateB = fileB.file_detail?.created_on
                ? new Date(fileB.file_detail.created_on).getTime()
                : 0;
            if (isNaN(dateA) && isNaN(dateB)) return 0;
            if (isNaN(dateA)) return 1; // Put invalid dates last or first
            if (isNaN(dateB)) return -1;
            return dateB - dateA;
        });
        return uniqueFilesArray;
    }, [apiResponse]);

    if (!apiResponse || apiResponse.length === 0) {
        return <EmptyState title={t('emptyState.heading')} description={t('emptyState.body')} />;
    }

    return (
        <SectionCard title={t('title')} description={t('description')} flush className="mt-5">
            <Table>
                <TableHeader>
                    <TableRow>
                        <TableHead className="w-1/3">{t('table.fileName')}</TableHead>
                        <TableHead className="w-1/5">{t('table.type')}</TableHead>
                        <TableHead className="w-1/4 text-center">{t('table.createdOn')}</TableHead>
                        <TableHead className="w-1/5 text-center">{t('table.actions')}</TableHead>
                    </TableRow>
                </TableHeader>
                <TableBody>
                    {processedFiles?.map((file) => (
                        <TableRow key={file.file_detail?.id}>
                            <TableCell className="font-medium">
                                <div className="flex flex-col items-start">
                                    <span className="truncate" title={file.file_detail?.file_name}>
                                        {file.file_detail?.file_name}
                                    </span>
                                    <div className="my-2 flex items-center gap-4">
                                        {file.file_detail?.file_type
                                            .toLowerCase()
                                            .includes('pdf') ||
                                        file.file_detail?.file_type
                                            .toLowerCase()
                                            .includes('document') ? (
                                            <>
                                                <GenerateQuestionsComponent
                                                    fileId={file.input_id || ''}
                                                />

                                                <ExtractQuestionsComponent
                                                    fileId={file.input_id || ''}
                                                />

                                                <TopicWiseQuestionsComponent
                                                    fileId={file.input_id || ''}
                                                />
                                            </>
                                        ) : (
                                            <>
                                                <GenerateQuestionsFromAudio
                                                    fileId={file.input_id || ''}
                                                />

                                                <EvaluateLectureComponent
                                                    fileId={file.input_id || ''}
                                                />
                                            </>
                                        )}
                                    </div>
                                </div>
                            </TableCell>
                            <TableCell>
                                <Badge className="whitespace-nowrap border-none shadow-none">
                                    {(() => {
                                        const IconComponent = getAIIconByMimeType(
                                            file.file_detail?.file_type || ''
                                        );
                                        return <IconComponent size={20} />;
                                    })()}
                                </Badge>
                            </TableCell>
                            <TableCell className="text-center text-caption text-neutral-600">
                                {AIFormatDate(file.file_detail?.created_on || '', tHelper)}
                            </TableCell>
                            <TableCell className="text-center">
                                <div className="flex items-center justify-center gap-x-1">
                                    {file.file_detail?.url ? (
                                        <>
                                            <Button
                                                variant="ghost"
                                                size="icon"
                                                asChild
                                                title={t('actions.download', {
                                                    fileName: file.file_detail.file_name,
                                                })}
                                            >
                                                <a
                                                    href={file.file_detail.url}
                                                    download={file.file_detail.file_name} // Suggests browser to download with this name
                                                    rel="noopener noreferrer"
                                                    aria-label={t('actions.download', {
                                                        fileName: file.file_detail.file_name,
                                                    })}
                                                >
                                                    <DownloadSimple className="size-4 text-gray-700 hover:text-gray-900" />
                                                </a>
                                            </Button>
                                        </>
                                    ) : (
                                        <span className="text-xs text-neutral-500">
                                            {t('actions.noFile')}
                                        </span>
                                    )}
                                </div>
                            </TableCell>
                        </TableRow>
                    ))}
                </TableBody>
            </Table>
        </SectionCard>
    );
}
export default ResourcesCard;
