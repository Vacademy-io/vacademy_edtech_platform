import {
    Dialog,
    DialogContent,
    DialogDescription,
    DialogHeader,
    DialogTitle,
} from '@/components/ui/dialog';
import { Skeleton } from '@/components/ui/skeleton';
import { LoadProblem } from '../../-components/ai-class/AiClassBits';
import { useAiClassText } from '../../-components/ai-class/useAiClassText';
import {
    useAiClassItem,
    type AiClassAvailability,
    type AiClassItem,
    type AiClassItemKind,
    type AiClassLanguage,
} from '../../-services/ai-class';
import { refusalSentence } from '../../-utils/ai-class';
import { AiClassQuizForm } from './AiClassQuizForm';
import { AiClassTopicForm } from './AiClassTopicForm';

/** Which topic or quiz is being written; no `itemId` for a new one. */
export interface ItemEditor {
    kind: AiClassItemKind;
    itemId?: string;
}

export function AiClassItemDialog({
    editor,
    availability,
    language,
    onSaved,
    onClose,
}: {
    editor: ItemEditor;
    availability?: AiClassAvailability;
    language?: AiClassLanguage;
    onSaved: (item: AiClassItem) => void;
    onClose: () => void;
}) {
    const { t } = useAiClassText();
    const existing = useAiClassItem(editor.itemId);
    const item = existing.data ?? null;
    const scope = editor.kind === 'topic' ? 'topic' : 'quiz';

    const renderForm = () => {
        if (editor.itemId && !item) {
            return existing.isError ? (
                <LoadProblem
                    text={refusalSentence(existing.error) ?? t(`${scope}.loadFailed`)}
                    onRetry={() => void existing.refetch()}
                />
            ) : (
                <Skeleton className="h-40 w-full" />
            );
        }
        return editor.kind === 'topic' ? (
            <AiClassTopicForm
                item={item}
                topic={availability?.topic}
                language={language}
                onSaved={onSaved}
                onCancel={onClose}
            />
        ) : (
            <AiClassQuizForm
                item={item}
                maxQuestions={availability?.quiz?.max_questions ?? 30}
                language={language}
                onSaved={onSaved}
                onCancel={onClose}
            />
        );
    };

    return (
        <Dialog open onOpenChange={(open) => (open ? undefined : onClose())}>
            <DialogContent className="flex max-h-screen w-11/12 max-w-2xl flex-col gap-4 overflow-y-auto">
                <DialogHeader>
                    <DialogTitle>
                        {t(editor.itemId ? `${scope}.editTitle` : `${scope}.addTitle`)}
                    </DialogTitle>
                    <DialogDescription>{t(`${scope}.help`)}</DialogDescription>
                </DialogHeader>
                {renderForm()}
            </DialogContent>
        </Dialog>
    );
}
