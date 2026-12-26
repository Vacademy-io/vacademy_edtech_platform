import { useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { FilePdf, YoutubeLogo } from '@phosphor-icons/react';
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
    readAiClassMaterial,
    updateAiClassItem,
    type AiClassAvailability,
    type AiClassItem,
    type AiClassLanguage,
} from '../../-services/ai-class';
import { partsWanted, refusalSentence } from '../../-utils/ai-class';

const LENGTHS = [5, 10, 15, 20, 30, 40, 50, 60, 75, 90];
const DEFAULT_MINUTES = 20;
const MIN_BRIEF = 10;
const MAX_MATERIAL = 40_000;
const MAX_PDF_BYTES = 15 * 1024 * 1024;

/** Writes (or changes) a topic the AI teacher will teach. */
export function AiClassTopicForm({
    item,
    topic,
    language,
    onSaved,
    onCancel,
}: {
    item: AiClassItem | null;
    topic: AiClassAvailability['topic'];
    language?: AiClassLanguage;
    onSaved: (item: AiClassItem) => void;
    onCancel: () => void;
}) {
    const { t, credits, minutes: minutesText } = useAiClassText();
    const queryClient = useQueryClient();
    const [title, setTitle] = useState(item?.title ?? '');
    const [brief, setBrief] = useState(item?.spec.brief ?? '');
    const [minutes, setMinutes] = useState(item?.spec.minutes ?? DEFAULT_MINUTES);
    const [audience, setAudience] = useState(item?.spec.audience ?? '');
    const [material, setMaterial] = useState(item?.spec.material ?? '');
    const [link, setLink] = useState('');
    const [reading, setReading] = useState(false);
    const [cut, setCut] = useState(false);
    const [saving, setSaving] = useState(false);
    const [problem, setProblem] = useState<string | null>(null);

    const lengths = LENGTHS.filter(
        (value) => value >= (topic?.min_minutes ?? 5) && value <= (topic?.max_minutes ?? 90)
    );
    const options = lengths.includes(minutes)
        ? lengths
        : [...lengths, minutes].sort((a, b) => a - b);

    const read = async (source: { file: File } | { url: string }) => {
        setReading(true);
        setProblem(null);
        try {
            const result = await readAiClassMaterial(source);
            const joined = [material.trim(), result.text.trim()].filter(Boolean).join('\n\n');
            setMaterial(joined.slice(0, MAX_MATERIAL));
            setCut(result.cut || joined.length > MAX_MATERIAL);
            if ('url' in source) setLink('');
        } catch (error) {
            setProblem(refusalSentence(error) ?? t('topic.readFailed'));
        } finally {
            setReading(false);
        }
    };

    const submit = async () => {
        if (!title.trim()) return setProblem(t('topic.needTitle'));
        if (brief.trim().length < MIN_BRIEF) return setProblem(t('topic.needBrief'));
        setSaving(true);
        setProblem(null);
        const body = {
            kind: 'topic' as const,
            title: title.trim(),
            language,
            spec: {
                brief: brief.trim(),
                minutes,
                ...(audience.trim() ? { audience: audience.trim() } : {}),
                ...(material.trim() ? { material: material.trim() } : {}),
            },
        };
        try {
            const saved = item
                ? await updateAiClassItem(item.id, body)
                : await createAiClassItem(body);
            queryClient.setQueryData(aiClassItemKey(saved.id), saved);
            onSaved(saved);
        } catch (error) {
            setProblem(refusalSentence(error) ?? t('topic.failed'));
            setSaving(false);
        }
    };

    return (
        <div className="flex flex-col gap-4">
            <div className="flex flex-col gap-2">
                <Label htmlFor="ai-topic-title">{t('topic.title')}</Label>
                <Input
                    id="ai-topic-title"
                    value={title}
                    maxLength={400}
                    onChange={(e) => setTitle(e.target.value)}
                />
            </div>
            <div className="flex flex-col gap-2">
                <Label htmlFor="ai-topic-brief">{t('topic.brief')}</Label>
                <Textarea
                    id="ai-topic-brief"
                    rows={4}
                    value={brief}
                    placeholder={t('topic.briefPlaceholder')}
                    onChange={(e) => setBrief(e.target.value)}
                />
            </div>
            <div className="flex flex-col gap-2 sm:max-w-xs">
                <Label htmlFor="ai-topic-length">{t('topic.length')}</Label>
                <Select value={String(minutes)} onValueChange={(v) => setMinutes(Number(v))}>
                    <SelectTrigger id="ai-topic-length">
                        <SelectValue />
                    </SelectTrigger>
                    <SelectContent>
                        {options.map((value) => (
                            <SelectItem key={value} value={String(value)}>
                                {minutesText(value)}
                            </SelectItem>
                        ))}
                    </SelectContent>
                </Select>
            </div>
            <div className="flex flex-col gap-2">
                <Label htmlFor="ai-topic-audience">{t('topic.audience')}</Label>
                <Input
                    id="ai-topic-audience"
                    value={audience}
                    placeholder={t('topic.audiencePlaceholder')}
                    onChange={(e) => setAudience(e.target.value)}
                />
            </div>
            <div className="flex flex-col gap-2">
                <Label htmlFor="ai-topic-material">{t('topic.material')}</Label>
                <Textarea
                    id="ai-topic-material"
                    rows={4}
                    maxLength={MAX_MATERIAL}
                    value={material}
                    onChange={(e) => setMaterial(e.target.value)}
                />
                {cut ? (
                    <p role="status" className="text-caption text-warning-700">
                        {t('topic.cut')}
                    </p>
                ) : null}
                <div className="flex flex-col gap-2">
                    <Label htmlFor="ai-topic-pdf" className="flex items-center gap-2">
                        <FilePdf size={16} />
                        {t('topic.readPdf')}
                    </Label>
                    <Input
                        id="ai-topic-pdf"
                        type="file"
                        accept="application/pdf"
                        disabled={reading}
                        onChange={(e) => {
                            const file = e.target.files?.[0];
                            e.target.value = '';
                            if (!file) return;
                            if (file.size > MAX_PDF_BYTES) return setProblem(t('topic.pdfTooBig'));
                            void read({ file });
                        }}
                    />
                </div>
                <div className="flex flex-col gap-2 sm:flex-row sm:items-center">
                    <Input
                        aria-label={t('topic.youtube')}
                        type="url"
                        placeholder={t('topic.youtube')}
                        value={link}
                        onChange={(e) => setLink(e.target.value)}
                    />
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="medium"
                        disable={reading || !link.trim()}
                        onClick={() => void read({ url: link.trim() })}
                    >
                        <YoutubeLogo size={16} className="me-1.5" />
                        {t('topic.readYoutube')}
                    </MyButton>
                </div>
                {reading ? (
                    <p role="status" className="text-caption text-neutral-500">
                        {t('topic.reading')}
                    </p>
                ) : null}
            </div>
            {problem ? (
                <p role="alert" className="text-caption text-danger-600">
                    {problem}
                </p>
            ) : null}
            <div className="flex flex-col gap-3 border-t border-neutral-100 pt-4">
                {topic ? (
                    <p className="text-caption text-neutral-500">
                        {t('topic.cost', {
                            credits: credits(
                                partsWanted(minutes, topic.part_minutes) * topic.credits_per_part
                            ),
                        })}
                    </p>
                ) : null}
                <div className="flex flex-wrap justify-end gap-2">
                    <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="medium"
                        onClick={onCancel}
                    >
                        {t('topic.cancel')}
                    </MyButton>
                    <MyButton
                        type="button"
                        buttonType="primary"
                        scale="medium"
                        disable={saving || reading}
                        onClick={() => void submit()}
                    >
                        {t('topic.submit')}
                    </MyButton>
                </div>
            </div>
        </div>
    );
}
