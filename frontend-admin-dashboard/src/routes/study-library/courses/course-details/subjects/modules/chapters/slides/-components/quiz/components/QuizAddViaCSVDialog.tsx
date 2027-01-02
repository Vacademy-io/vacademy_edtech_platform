import { useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Dialog, DialogContent } from '@/components/ui/dialog';
import { MyButton } from '@/components/design-system/button';
import { FileCsv, FileXls, DownloadSimple, UploadSimple, X } from '@phosphor-icons/react';
import { UploadQuestionPaperFormType } from '@/routes/assessment/question-papers/-components/QuestionPaperUpload';
import {
    downloadQuizCsvTemplate,
    downloadQuizExcelTemplate,
    parseQuizFile,
    type ParseError,
} from '../utils/quiz-csv';
import { actionName } from '@/lib/action-names';

interface QuizAddViaCSVDialogProps {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    onQuestionsReady: (questions: UploadQuestionPaperFormType['questions']) => void;
}

const QuizAddViaCSVDialog = ({
    open,
    onOpenChange,
    onQuestionsReady,
}: QuizAddViaCSVDialogProps) => {
    const { t } = useTranslation('studyLibraryQuizAddViaCSVDialog');
    const fileInputRef = useRef<HTMLInputElement>(null);
    const [selectedFile, setSelectedFile] = useState<File | null>(null);
    const [parseErrors, setParseErrors] = useState<ParseError[]>([]);
    const [parsedCount, setParsedCount] = useState<number | null>(null);

    const handleFileChange = (e: React.ChangeEvent<HTMLInputElement>) => {
        const file = e.target.files?.[0];
        if (file) {
            setSelectedFile(file);
            setParseErrors([]);
            setParsedCount(null);
        }
    };

    const handleUpload = async () => {
        if (!selectedFile) return;

        const { questions, errors } = await parseQuizFile(selectedFile, t);
        setParseErrors(errors);
        setParsedCount(questions.length);

        if (questions.length > 0) {
            onQuestionsReady(questions);
            if (errors.length === 0) {
                handleReset();
                onOpenChange(false);
            }
        }
    };

    const handleReset = () => {
        setSelectedFile(null);
        setParseErrors([]);
        setParsedCount(null);
        if (fileInputRef.current) fileInputRef.current.value = '';
    };

    const handleClose = (nextOpen: boolean) => {
        if (!nextOpen) handleReset();
        onOpenChange(nextOpen);
    };

    return (
        <Dialog open={open} onOpenChange={handleClose}>
            <DialogContent className="no-scrollbar !m-0 flex h-auto !w-full !max-w-lg flex-col !gap-0 overflow-y-auto !rounded-lg !p-0">
                {/* Header */}
                <div className="flex items-center justify-between border-b border-neutral-200 px-5 py-4">
                    <h2 className="font-semibold text-neutral-900">{t('uploadQuestions')}</h2>
                    <button
                        title={actionName('close')}
                        type="button"
                        className="text-neutral-500 hover:text-neutral-700"
                        onClick={() => onOpenChange(false)}
                    >
                        <X size={18} />
                    </button>
                </div>

                <div className="flex flex-col gap-5 p-5">
                    {/* Template downloads */}
                    <div className="flex items-center justify-between rounded-lg border border-neutral-200 bg-neutral-50 px-4 py-3">
                        <div>
                            <p className="text-sm font-medium text-neutral-700">
                                {t('downloadTemplate')}
                            </p>
                            <p className="text-xs text-neutral-500">
                                {t('supportedQuestionTypes')}
                            </p>
                        </div>
                        <div className="flex gap-2">
                            <MyButton
                                type="button"
                                buttonType="secondary"
                                scale="small"
                                layoutVariant="default"
                                onClick={downloadQuizCsvTemplate}
                            >
                                <DownloadSimple size={14} />
                                {t('csv')}
                            </MyButton>
                            <MyButton
                                type="button"
                                buttonType="secondary"
                                scale="small"
                                layoutVariant="default"
                                onClick={downloadQuizExcelTemplate}
                            >
                                <DownloadSimple size={14} />
                                {t('excel')}
                            </MyButton>
                        </div>
                    </div>

                    {/* Column reference */}
                    <div className="rounded-lg border border-neutral-200 bg-neutral-50 px-4 py-3 text-xs text-neutral-600">
                        <p className="mb-1 font-medium">{t('columnsLabel')}</p>
                        <code className="block text-neutral-500">
                            question_text, question_type, option_a, option_b, option_c, option_d,
                            correct_answer, explanation
                        </code>
                        <p className="mt-2 text-neutral-500">{t('columnsHelp')}</p>
                        <p className="mt-2 text-neutral-500">
                            <span className="font-medium text-neutral-500">
                                {t('multipleCorrectAnswersLabel')}
                            </span>{' '}
                            {t('multipleCorrectAnswersHelpBefore')}{' '}
                            <code className="text-neutral-500">&quot;A,C&quot;</code>{' '}
                            {t('multipleCorrectAnswersHelpAfter')}
                        </p>
                    </div>

                    {/* File drop zone */}
                    <div
                        className="flex cursor-pointer flex-col items-center justify-center gap-3 rounded-lg border border-dashed border-neutral-300 bg-neutral-50 p-8 transition-colors hover:border-primary-400 hover:bg-primary-50"
                        onClick={() => fileInputRef.current?.click()}
                    >
                        <div className="flex gap-2">
                            <FileCsv size={36} className="text-primary-400" />
                            <FileXls size={36} className="text-green-500" />
                        </div>
                        {selectedFile ? (
                            <div className="text-center">
                                <p className="text-sm font-medium text-primary-600">
                                    {selectedFile.name}
                                </p>
                                <p className="text-xs text-neutral-500">
                                    {(selectedFile.size / 1024).toFixed(1)} KB
                                </p>
                            </div>
                        ) : (
                            <div className="text-center">
                                <p className="text-sm font-medium text-neutral-700">
                                    {t('clickToSelectFile')}
                                </p>
                                <p className="text-xs text-neutral-500">
                                    {t('supportedFileTypes')}
                                </p>
                            </div>
                        )}
                        <input
                            ref={fileInputRef}
                            type="file"
                            accept=".csv,.xlsx,.xls"
                            className="hidden"
                            onChange={handleFileChange}
                        />
                    </div>

                    {/* Parse summary */}
                    {parsedCount !== null && parsedCount > 0 && parseErrors.length > 0 && (
                        <div className="rounded-md border border-yellow-200 bg-yellow-50 px-3 py-2">
                            <p className="text-sm font-medium text-yellow-700">
                                {t('parseSummary.added', { count: parsedCount })}{' '}
                                {t('parseSummary.skipped', { count: parseErrors.length })}
                            </p>
                        </div>
                    )}

                    {/* Parse errors */}
                    {parseErrors.length > 0 && (
                        <div className="max-h-40 overflow-y-auto rounded-md border border-red-200 bg-red-50 px-3 py-2">
                            <p className="mb-1 text-sm font-medium text-red-700">
                                {t('parseErrorsHeading', { count: parseErrors.length })}
                            </p>
                            {parseErrors.map((err, i) => (
                                <p key={i} className="text-xs text-red-600">
                                    {t('rowError', { row: err.row, message: err.message })}
                                </p>
                            ))}
                            {parsedCount !== null && parsedCount === 0 && (
                                <p className="mt-1 text-xs font-medium text-red-700">
                                    {t('noValidQuestionsFound')}
                                </p>
                            )}
                        </div>
                    )}
                </div>

                {/* Footer */}
                <div className="flex justify-end gap-3 border-t border-neutral-200 px-5 py-4">
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="medium"
                        layoutVariant="default"
                        onClick={() => onOpenChange(false)}
                    >
                        {t('cancel')}
                    </MyButton>
                    <MyButton
                        type="button"
                        buttonType="primary"
                        scale="medium"
                        layoutVariant="default"
                        onClick={handleUpload}
                        disabled={!selectedFile}
                    >
                        <UploadSimple size={16} />
                        {t('parseAndPreview')}
                    </MyButton>
                </div>
            </DialogContent>
        </Dialog>
    );
};

export default QuizAddViaCSVDialog;
