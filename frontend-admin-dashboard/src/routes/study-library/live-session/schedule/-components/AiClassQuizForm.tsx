import { useRef, useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { ClipboardText, Plus, Sparkle } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import {
    Select,
    SelectContent,
    SelectItem,
    SelectTrigger,
    SelectValue,
} from '@/components/ui/select';
import { Textarea } from '@/components/ui/textarea';
import { useAiClassText } from '../../-components/ai-class/useAiClassText';
import {
    aiClassItemKey,
    createAiClassItem,
    draftAiClassQuestions,
    updateAiClassItem,
    type AiClassItem,
    type AiClassLanguage,
} from '../../-services/ai-class';
import { refusalSentence } from '../../-utils/ai-class';
import {
    blankQuestion,
    draftFromQuestion,
    isBlankQuestion,
    parseQuizText,
    quizQuestions,
    type DraftQuestion,
} from '../../-utils/ai-class-quiz';
import { AiClassQuestionEditor } from './AiClassQuestionEditor';

const COUNTS = Array.from({ length: 15 }, (_, i) => i + 1);

type Keyed = DraftQuestion & { key: number };

/** Writes (or changes) a quiz the AI teacher will run. */
export function AiClassQuizForm({
    item,
    maxQuestions,
    language,
    onSaved,
    onCancel,
}: {
    item: AiClassItem | null;
    maxQuestions: number;
    language?: AiClassLanguage;
    onSaved: (item: AiClassItem) => void;
    onCancel: () => void;
}) {
    const { t } = useAiClassText();
    const queryClient = useQueryClient();
    const nextKey = useRef(0);
    const keyed = (q: DraftQuestion): Keyed => ({ ...q, key: nextKey.current++ });
    const [title, setTitle] = useState(item?.title ?? '');
    const [questions, setQuestions] = useState<Keyed[]>(() =>
        (item?.spec.questions?.map(draftFromQuestion) ?? [blankQuestion()]).map(keyed)
    );
    const [pasted, setPasted] = useState('');
    const [topic, setTopic] = useState('');
    const [count, setCount] = useState(5);
    const [drafting, setDrafting] = useState(false);
    const [saving, setSaving] = useState(false);
    const [problem, setProblem] = useState<string | null>(null);
    const [pasteNote, setPasteNote] = useState<string | null>(null);

    /** Adds questions at the end, in place of an empty one. Returns false when some did not fit. */
    const append = (added: DraftQuestion[]) => {
        const written = questions.filter((q) => !isBlankQuestion(q));
        const room = Math.max(0, maxQuestions - written.length);
        setQuestions([...written, ...added.slice(0, room).map(keyed)]);
        return added.length <= room;
    };

    const addPasted = () => {
        const { questions: found, unmatched } = parseQuizText(pasted);
        if (found.length === 0) return setPasteNote(t('quiz.pasteNothing'));
        const fitted = append(found);
        const notes = [
            fitted ? '' : t('quiz.full', { max: maxQuestions }),
            unmatched > 0 ? t('quiz.pasteUnmatched', { count: unmatched }) : '',
        ].filter(Boolean);
        setPasteNote(notes.join(' ') || null);
        setPasted('');
    };

    const draft = async () => {
        setDrafting(true);
        setProblem(null);
        try {
            const found = await draftAiClassQuestions({ topic: topic.trim(), count, language });
            if (!append(found.map(draftFromQuestion))) {
                setProblem(t('quiz.full', { max: maxQuestions }));
            }
        } catch (error) {
            setProblem(refusalSentence(error) ?? t('quiz.draftFailed'));
        } finally {
            setDrafting(false);
        }
    };

    const submit = async () => {
        if (!title.trim()) return setProblem(t('quiz.needTitle'));
        const result = quizQuestions(questions);
        if ('problem' in result) {
            return setProblem(t(`quiz.${result.problem.key}`, { number: result.problem.number }));
        }
        setSaving(true);
        setProblem(null);
        const body = {
            kind: 'quiz' as const,
            title: title.trim(),
            language,
            spec: { questions: result.questions },
        };
        try {
            const saved = item
                ? await updateAiClassItem(item.id, body)
                : await createAiClassItem(body);
            queryClient.setQueryData(aiClassItemKey(saved.id), saved);
            onSaved(saved);
        } catch (error) {
            setProblem(refusalSentence(error) ?? t('quiz.failed'));
            setSaving(false);
        }
    };

    const move = (index: number, step: -1 | 1) => {
        const next = [...questions];
        const a = next[index];
        const b = next[index + step];
        if (!a || !b) return;
        next[index] = b;
        next[index + step] = a;
        setQuestions(next);
    };

    return (
        <div className="flex flex-col gap-4">
            <div className="flex flex-col gap-2">
                <Label htmlFor="ai-quiz-title">{t('quiz.title')}</Label>
                <Input
                    id="ai-quiz-title"
                    value={title}
                    maxLength={400}
                    onChange={(e) => setTitle(e.target.value)}
                />
            </div>
            <div className="flex flex-col gap-2 rounded-md border border-neutral-200 bg-neutral-50 p-3">
                <Label htmlFor="ai-quiz-paste">{t('quiz.paste')}</Label>
                <p className="text-caption text-neutral-500">{t('quiz.pasteHint')}</p>
                <Textarea
                    id="ai-quiz-paste"
                    rows={4}
                    value={pasted}
                    onChange={(e) => setPasted(e.target.value)}
                />
                <div>
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="small"
                        disable={!pasted.trim()}
                        onClick={addPasted}
                    >
                        <ClipboardText size={14} className="me-1.5" />
                        {t('quiz.pasteAdd')}
                    </MyButton>
                </div>
                {pasteNote ? (
                    <p role="status" className="text-caption text-warning-700">
                        {pasteNote}
                    </p>
                ) : null}
            </div>
            <div className="flex flex-col gap-2 rounded-md border border-neutral-200 bg-neutral-50 p-3">
                <p className="text-body font-semibold text-neutral-700">{t('quiz.draft')}</p>
                <div className="flex flex-col gap-2 sm:flex-row sm:items-end">
                    <div className="flex flex-1 flex-col gap-2">
                        <Label htmlFor="ai-quiz-topic">{t('quiz.draftTopic')}</Label>
                        <Input
                            id="ai-quiz-topic"
                            value={topic}
                            maxLength={2000}
                            onChange={(e) => setTopic(e.target.value)}
                        />
                    </div>
                    <div className="flex flex-col gap-2 sm:w-24">
                        <Label htmlFor="ai-quiz-count">{t('quiz.draftCount')}</Label>
                        <Select value={String(count)} onValueChange={(v) => setCount(Number(v))}>
                            <SelectTrigger id="ai-quiz-count">
                                <SelectValue />
                            </SelectTrigger>
                            <SelectContent>
                                {COUNTS.map((value) => (
                                    <SelectItem key={value} value={String(value)}>
                                        {value}
                                    </SelectItem>
                                ))}
                            </SelectContent>
                        </Select>
                    </div>
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="medium"
                        disable={drafting || !topic.trim()}
                        onClick={() => void draft()}
                    >
                        <Sparkle size={16} className="me-1.5" />
                        {drafting ? t('quiz.drafting') : t('quiz.draftButton')}
                    </MyButton>
                </div>
            </div>
            {questions.map((question, index) => (
                <AiClassQuestionEditor
                    key={question.key}
                    question={question}
                    index={index}
                    count={questions.length}
                    onChange={(next) =>
                        setQuestions(
                            questions.map((q, i) =>
                                i === index ? { ...next, key: question.key } : q
                            )
                        )
                    }
                    onMove={(step) => move(index, step)}
                    onRemove={() => setQuestions(questions.filter((_, i) => i !== index))}
                />
            ))}
            {questions.length < maxQuestions ? (
                <div>
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="small"
                        onClick={() => setQuestions([...questions, keyed(blankQuestion())])}
                    >
                        <Plus size={14} className="me-1.5" />
                        {t('quiz.addQuestion')}
                    </MyButton>
                </div>
            ) : (
                <p className="text-caption text-neutral-500">
                    {t('quiz.full', { max: maxQuestions })}
                </p>
            )}
            {problem ? (
                <p role="alert" className="text-caption text-danger-600">
                    {problem}
                </p>
            ) : null}
            <div className="flex flex-wrap justify-end gap-2 border-t border-neutral-100 pt-4">
                <MyButton type="button" buttonType="secondary" scale="medium" onClick={onCancel}>
                    {t('quiz.cancel')}
                </MyButton>
                <MyButton
                    type="button"
                    buttonType="primary"
                    scale="medium"
                    disable={saving || drafting}
                    onClick={() => void submit()}
                >
                    {t(item ? 'quiz.save' : 'quiz.submit')}
                </MyButton>
            </div>
        </div>
    );
}
