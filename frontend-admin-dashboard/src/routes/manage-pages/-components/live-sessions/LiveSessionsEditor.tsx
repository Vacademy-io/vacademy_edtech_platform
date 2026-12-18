import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Switch } from '@/components/ui/switch';

interface LiveSessionsEditorProps {
    component: { id: string; props: Record<string, any> };
    pageId: string;
    updateComponent: (pageId: string, componentId: string, patch: { props: Record<string, any> }) => void;
}

const clampInt = (value: string, min: number, max: number, fallback: number) =>
    Math.min(max, Math.max(min, Math.round(Number(value)) || fallback));

/**
 * Property panel of the `liveSessions` section: upcoming public live classes / webinars
 * as cards. Which sessions appear is decided on the class itself (tick "Publish to Course
 * Catalogue" when scheduling a public class); the section reads them live.
 */
export function LiveSessionsEditor({ component, pageId, updateComponent }: LiveSessionsEditorProps) {
    const props = component.props || {};
    const updateProp = (key: string, value: unknown) =>
        updateComponent(pageId, component.id, { props: { ...props, [key]: value } });

    return (
        <div className="flex flex-col gap-4">
            <div className="grid gap-1.5">
                <Label className="text-xs">Title</Label>
                <Input value={props.title ?? ''} onChange={(e) => updateProp('title', e.target.value)} />
            </div>
            <div className="grid gap-1.5">
                <Label className="text-xs">Subtitle</Label>
                <Input value={props.subtitle ?? ''} onChange={(e) => updateProp('subtitle', e.target.value)} />
            </div>
            <div className="grid gap-1.5">
                <Label className="text-xs">Columns (desktop)</Label>
                <Input
                    type="number"
                    min={2}
                    max={4}
                    value={props.columns ?? 3}
                    onChange={(e) => updateProp('columns', clampInt(e.target.value, 2, 4, 3))}
                />
            </div>
            <div className="grid gap-1.5">
                <Label className="text-xs">Most classes to show</Label>
                <Input
                    type="number"
                    min={1}
                    max={24}
                    value={props.limit ?? 6}
                    onChange={(e) => updateProp('limit', clampInt(e.target.value, 1, 24, 6))}
                />
            </div>
            <div className="grid gap-1.5">
                <Label className="text-xs">Look ahead (days)</Label>
                <Input
                    type="number"
                    min={1}
                    max={90}
                    value={props.days ?? 90}
                    onChange={(e) => updateProp('days', clampInt(e.target.value, 1, 90, 90))}
                />
            </div>
            <div className="grid gap-1.5">
                <Label className="text-xs">Button label</Label>
                <Input
                    value={props.registerLabel ?? ''}
                    placeholder="Register"
                    onChange={(e) => updateProp('registerLabel', e.target.value)}
                />
            </div>
            <div className="flex items-center justify-between">
                <Label className="text-xs">Show price</Label>
                <Switch checked={props.showPrice !== false} onCheckedChange={(v) => updateProp('showPrice', v)} />
            </div>
            <p className="text-2xs text-neutral-500">
                To list a class here, schedule it as a <b>Public Class</b> and tick{' '}
                <b>Publish to Course Catalogue</b>. Only upcoming published classes appear on the site.
            </p>
        </div>
    );
}
