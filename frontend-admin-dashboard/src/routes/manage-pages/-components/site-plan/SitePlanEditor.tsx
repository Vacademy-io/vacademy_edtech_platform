import { useTranslation } from 'react-i18next';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Switch } from '@/components/ui/switch';
import { Textarea } from '@/components/ui/textarea';
import { CampaignPicker } from '../CampaignPicker';
import { useSitePlans } from '../../-hooks/use-site-plans';

interface SitePlanEditorProps {
    component: { id: string; props: Record<string, any> };
    pageId: string;
    updateComponent: (
        pageId: string,
        componentId: string,
        patch: { props: Record<string, any> }
    ) => void;
}

/** Property panel of a Plot Layout section: which layout, the copy, and who a buyer contacts. */
export const SitePlanEditor = ({ component, pageId, updateComponent }: SitePlanEditorProps) => {
    const { t } = useTranslation('sitePlans');
    const { props } = component;
    const { data: plans } = useSitePlans();
    const set = (key: string, value: unknown) =>
        updateComponent(pageId, component.id, { props: { ...props, [key]: value } });
    const field = (key: string) => (
        <div className="space-y-1" key={key}>
            <Label htmlFor={`sp-${key}`}>{t(`editor.${key}`)}</Label>
            <Input aria-label={t(`editor.${key}`)} id={`sp-${key}`} value={props[key] ?? ''} onChange={(e) => set(key, e.target.value)} />
        </div>
    );
    const toggle = (key: string, on: boolean) => (
        <div className="flex items-center justify-between gap-3" key={key}>
            <Label htmlFor={`sp-${key}`}>{t(`editor.${key}`)}</Label>
            <Switch aria-label={t(`editor.${key}`)} id={`sp-${key}`} checked={on} onCheckedChange={(v) => set(key, v)} />
        </div>
    );
    return (
        <div className="space-y-4" data-site-plan-editor>
            <div className="space-y-1">
                <Label htmlFor="sp-plan">{t('editor.planId')}</Label>
                <select
                    id="sp-plan"
                    value={props.planId ?? ''}
                    onChange={(e) => set('planId', e.target.value)}
                    className="h-9 w-full rounded border border-neutral-300 bg-white px-2 text-body"
                >
                    <option value="">{t('editor.choose')}</option>
                    {(plans ?? []).map((p) => (
                        <option key={p.id} value={p.id}>
                            {p.name}
                        </option>
                    ))}
                </select>
                <p className="text-caption text-neutral-500">
                    {plans?.length ? t('editor.statusHint') : t('none')}
                </p>
                {!!plans?.length && (
                    <a
                        href={`/manage-pages/site-plans${props.planId ? `?plan=${encodeURIComponent(props.planId)}` : ''}`}
                        target="_blank"
                        rel="noopener noreferrer"
                        className="text-body font-medium text-primary-500"
                    >
                        {t('editor.open')}
                    </a>
                )}
            </div>
            {['headerText', 'subheading', 'phone', 'whatsapp'].map(field)}
            <div className="space-y-1">
                <Label htmlFor="sp-message">{t('editor.whatsappMessage')}</Label>
                <Textarea
                    id="sp-message"
                    rows={2}
                    value={props.whatsappMessage ?? ''}
                    onChange={(e) => set('whatsappMessage', e.target.value)}
                />
                <p className="text-caption text-neutral-500">{t('editor.messageHint')}</p>
            </div>
            <div className="space-y-1">
                <CampaignPicker
                    label={t('editor.audienceId')}
                    value={props.audienceId || ''}
                    onChange={(id, name) =>
                        updateComponent(pageId, component.id, {
                            props: { ...props, audienceId: id, audienceName: name },
                        })
                    }
                />
                <p className="text-caption text-neutral-500">{t('editor.audienceHint')}</p>
            </div>
            {field('directionsUrl')}
            {field('note')}
            {toggle('showAvailableList', props.showAvailableList !== false)}
            {toggle('show3d', props.show3d === true)}
            {props.show3d === true && (
                <>
                    {field('gateSign3d')}
                    {toggle('parkAmenities3d', props.parkAmenities3d === true)}
                    {toggle('houses3d', props.houses3d !== false)}
                    <p className="text-caption text-neutral-500">{t('editor.hint3d')}</p>
                </>
            )}
        </div>
    );
};
