import { createContext, useContext, useEffect, useMemo, useRef, useState } from 'react';
import { Plus, Trash, CaretDown, CaretRight, ArrowUp, ArrowDown } from '@phosphor-icons/react';
import { useQuery } from '@tanstack/react-query';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Switch } from '@/components/ui/switch';
import { Textarea } from '@/components/ui/textarea';
import { Button } from '@/components/ui/button';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { cn } from '@/lib/utils';
import { fetchCollectionTree } from '@/routes/commerce/-shared/catalogue-api';
import type { CommerceCollection } from '@/routes/commerce/-shared/commerce-types';
import { ImageUploadField } from './ImageUploadField';
import type { ImageSlotId } from '../-utils/image-slots';
import { findPropPath, onFieldFocusRequest, takeFieldFocus, type PropPath } from '../-utils/field-focus';

/**
 * Property editor for blocks that have no hand-written editor (all Commerce
 * blocks, and anything new). It reads the block's own props and picks a
 * field per value:
 *  - image keys → upload + crop (ImageUploadField), URL box still there
 *  - collection keys → a list of the shop's collections by name
 *  - long text keys → multi-line box
 *  - dates → date picker
 *  - booleans → switch
 *  - objects → a titled group
 *  - lists → cards you can add, remove and reorder
 * Clicking text or a picture in the preview opens the field holding it
 * (see -utils/field-focus).
 */

const IMAGE_KEY = /^(image|imageMobile|src|avatar|logo|icon|photo|thumbnail|backgroundImage|bgImage|cover|coverImage|art)$/i;
const LONG_TEXT_KEY = /^(text|description|quote|excerpt|answer|body|consentText|successText|message|whatsappMessage|note|updatedNote|subtitle|bio|content)$/i;
const COLLECTION_KEY = /^(collection|collectionId|collectionSlug)$/;
const COLLECTION_LIST_KEY = /^(collectionIds|collections|collectionSlugs)$/;
const DATE_VALUE = /^\d{4}-\d{2}-\d{2}$/;

/** Fixed choices of a block's style props, shown as a dropdown: [value, label]. */
const CHOICES: Record<string, Record<string, [string, string][]>> = {
    commerceHero: {
        layout: [
            ['split', 'Photo beside the words'],
            ['cover', 'Full-width photo, words on it'],
            ['panel', 'Full-width, words on a deep panel'],
            ['letter', 'Paper, lettered tagline, soft-edged photo'],
            ['wheel', 'Charkha wheel of the making steps'],
        ],
        imageFocus: [['center', 'Centre'], ['left', 'Left'], ['right', 'Right']],
    },
    commerceSteps: { layout: [['cards', 'Cards'], ['journey', 'Journey (large numbered rows)'], ['thread', 'Thread (round photos on one line)'], ['wheel', 'Charkha wheel']] },
    commerceImpactBand: { tone: [['light', 'Light'], ['dark', 'Dark band with photo'], ['paper', 'Paper, lettered figures']] },
    commerceVisitorQuotes: { variant: [['cards', 'Cards'], ['memories', 'Memories (soft-edged photos)']] },
    commerceCategoryRail: { tileShape: [['', 'Cards'], ['arch', 'Arches'], ['swatch', 'Cloth swatches']], size: [['', 'Standard'], ['compact', 'Compact']] },
    commerceCollectionGrid: { tileShape: [['', 'Cards'], ['arch', 'Arches'], ['swatch', 'Cloth swatches']] },
};
const DEFAULT_CHOICE = '__default__';
const DATE_KEY = /date$/i;

/** The crop shape each Commerce image is shown at on the storefront. */
const SLOT_BY_BLOCK: Record<string, Record<string, ImageSlotId>> = {
    commerceHero: { image: 'gallery' },
    commerceFeature: { image: 'gallery' },
    commerceOccasionBanner: { image: 'card' },
    commerceStoryCards: { image: 'portrait' },
    commerceRecognitionStrip: { image: 'square' },
    commerceNewsCarousel: { image: 'gallery' },
    commerceBannerCarousel: { image: 'free', imageMobile: 'portrait' },
    commerceNotFound: { image: 'square' },
};

const slotFor = (blockType: string, key: string): ImageSlotId => {
    const byBlock = SLOT_BY_BLOCK[blockType]?.[key];
    if (byBlock) return byBlock;
    if (/avatar/i.test(key)) return 'avatar';
    if (/logo/i.test(key)) return 'logo';
    if (/icon/i.test(key)) return 'tileIcon';
    if (/background|bg/i.test(key)) return 'background';
    return 'free';
};

const humanize = (key: string) => {
    const words = key
        .replace(/([a-z0-9])([A-Z])/g, '$1 $2')
        .replace(/[_-]+/g, ' ')
        .trim()
        .toLowerCase();
    return words.charAt(0).toUpperCase() + words.slice(1);
};

const isImageKey = (key: string | number, value: unknown) =>
    typeof key === 'string' &&
    IMAGE_KEY.test(key) &&
    (value === '' || value == null || (typeof value === 'string' && !/\s/.test(value)));

/** An empty copy of a list item, so "Add" gives the same fields. */
const blankLike = (sample: unknown): unknown => {
    if (Array.isArray(sample)) return [];
    if (sample && typeof sample === 'object') {
        return Object.fromEntries(Object.entries(sample).map(([k, v]) => [k, blankLike(v)]));
    }
    if (typeof sample === 'number') return 0;
    if (typeof sample === 'boolean') return false;
    return '';
};

const setIn = (root: any, path: PropPath, value: unknown): any => {
    if (path.length === 0) return value;
    const [head, ...rest] = path;
    const base = Array.isArray(root) ? [...root] : { ...(root || {}) };
    (base as any)[head as any] = setIn(root?.[head as any], rest, value);
    return base;
};

const pathKey = (path: PropPath) => path.join('.');

/** A short title for a list card: its name/title/label, else "Item n". */
const itemTitle = (item: unknown, index: number) => {
    if (item && typeof item === 'object') {
        const o = item as Record<string, unknown>;
        const named = [o.name, o.title, o.label, o.headline, o.question, o.value, o.text].find(
            (v) => typeof v === 'string' && v.trim(),
        ) as string | undefined;
        if (named) return `${index + 1}. ${named.length > 40 ? `${named.slice(0, 40)}…` : named}`;
    } else if (typeof item === 'string' && item.trim()) {
        return `${index + 1}. ${item}`;
    }
    return `Item ${index + 1}`;
};

// ─── Click-to-edit focus ─────────────────────────────────────────────────────

const FocusContext = createContext<{ path: string | null; nonce: number }>({ path: null, nonce: 0 });

/** Scrolls a field into view, focuses its box and flashes it once. */
const useFocusTarget = (path: PropPath) => {
    const { path: focusPath, nonce } = useContext(FocusContext);
    const ref = useRef<HTMLDivElement>(null);
    const focused = focusPath === pathKey(path);
    useEffect(() => {
        if (!focused || !ref.current) return;
        const el = ref.current;
        const frame = requestAnimationFrame(() => {
            el.scrollIntoView({ block: 'center', behavior: 'smooth' });
            el.querySelector<HTMLElement>('input:not([type=file]), textarea, button')?.focus({ preventScroll: true });
        });
        return () => cancelAnimationFrame(frame);
    }, [focused, nonce]);
    return { ref, focused };
};

const focusRing = (focused: boolean) => cn('rounded-md transition-shadow', focused && 'ring-2 ring-primary-400 ring-offset-2');

// ─── Collections ─────────────────────────────────────────────────────────────

interface CollectionOption {
    slug: string;
    label: string;
}

const collectionName = (c: CommerceCollection) =>
    c.name_i18n?.en || c.name_i18n?.hi || Object.values(c.name_i18n || {})[0] || c.slug || c.id;

const flattenCollections = (tree: CommerceCollection[], depth = 0, out: CollectionOption[] = []) => {
    for (const c of tree) {
        if (c.slug) out.push({ slug: c.slug, label: `${'— '.repeat(depth)}${collectionName(c)}` });
        if (c.children?.length) flattenCollections(c.children, depth + 1, out);
    }
    return out;
};

const useCollectionOptions = () =>
    useQuery({
        queryKey: ['page-editor', 'commerce-collections'],
        queryFn: async () => flattenCollections(await fetchCollectionTree()),
        staleTime: 60_000,
        retry: false,
    });

const NONE = '__none__';

/** A collection picked by name; stores the slug the storefront reads. Falls
 *  back to a text box when the shop's collections cannot be read. */
const CollectionPicker = ({ value, onChange }: { value: string; onChange: (slug: string) => void }) => {
    const { data, isError, isPending } = useCollectionOptions();
    if (isError || (!isPending && !data?.length)) {
        return <Input value={value} onChange={(e) => onChange(e.target.value.trim())} placeholder="collection-slug" />;
    }
    const options = data ?? [];
    const known = !value || options.some((o) => o.slug === value);
    return (
        <Select value={value || NONE} onValueChange={(v) => onChange(v === NONE ? '' : v)} disabled={isPending}>
            <SelectTrigger>
                <SelectValue placeholder={isPending ? 'Loading collections…' : 'Choose a collection'} />
            </SelectTrigger>
            <SelectContent>
                <SelectItem value={NONE}>None</SelectItem>
                {!known && <SelectItem value={value}>{value} (not found in the shop)</SelectItem>}
                {options.map((o) => (
                    <SelectItem key={o.slug} value={o.slug}>
                        {o.label}
                    </SelectItem>
                ))}
            </SelectContent>
        </Select>
    );
};

// ─── Fields ──────────────────────────────────────────────────────────────────

interface FieldProps {
    blockType: string;
    name: string | number;
    value: unknown;
    onChange: (next: unknown) => void;
    path: PropPath;
}

const Field = (props: FieldProps) => {
    const { name, value } = props;
    if (Array.isArray(value)) {
        const label = typeof name === 'string' ? humanize(name) : `Item ${name + 1}`;
        return (
            <ListField
                blockType={props.blockType}
                label={label}
                items={value}
                onChange={props.onChange}
                path={props.path}
                collections={typeof name === 'string' && COLLECTION_LIST_KEY.test(name)}
            />
        );
    }
    if (value && typeof value === 'object') {
        return (
            <GroupField
                blockType={props.blockType}
                label={typeof name === 'string' ? humanize(name) : `Item ${name + 1}`}
                value={value as Record<string, unknown>}
                onChange={props.onChange}
                path={props.path}
            />
        );
    }
    return <LeafField {...props} />;
};

const LeafField = ({ blockType, name, value, onChange, path }: FieldProps) => {
    const { ref, focused } = useFocusTarget(path);
    const label = typeof name === 'string' ? humanize(name) : '';
    let body: JSX.Element | null = null;

    if (isImageKey(name, value)) {
        body = (
            <ImageUploadField
                label={label}
                value={(value as string) || ''}
                onChange={(url) => onChange(url)}
                slot={slotFor(blockType, String(name))}
                aiKind="photo"
            />
        );
    } else if (typeof value === 'boolean') {
        body = (
            <div className="flex items-center justify-between gap-3">
                <Label>{label}</Label>
                <Switch aria-label={label} checked={value} onCheckedChange={(c) => onChange(c)} />
            </div>
        );
    } else if (typeof value === 'number') {
        body = (
            <div className="space-y-1.5">
                <Label>{label}</Label>
                <Input aria-label={label}
                    type="number"
                    value={Number.isFinite(value) ? value : ''}
                    onChange={(e) => onChange(e.target.value === '' ? 0 : Number(e.target.value))}
                />
            </div>
        );
    } else if (typeof value === 'string' || value == null) {
        const str = value ?? '';
        let input: JSX.Element;
        const choices = typeof name === 'string' ? CHOICES[blockType]?.[name] : undefined;
        if (choices) {
            input = (
                <Select value={str || DEFAULT_CHOICE} onValueChange={(v) => onChange(v === DEFAULT_CHOICE ? '' : v)}>
                    <SelectTrigger>
                        <SelectValue />
                    </SelectTrigger>
                    <SelectContent>
                        {choices.map(([v, l]) => (
                            <SelectItem key={v || DEFAULT_CHOICE} value={v || DEFAULT_CHOICE}>
                                {l}
                            </SelectItem>
                        ))}
                        {str && !choices.some(([v]) => v === str) && <SelectItem value={str}>{str}</SelectItem>}
                    </SelectContent>
                </Select>
            );
        } else if (typeof name === 'string' && COLLECTION_KEY.test(name)) {
            input = <CollectionPicker value={str} onChange={onChange} />;
        } else if (typeof name === 'string' && DATE_KEY.test(name) && (str === '' || DATE_VALUE.test(str))) {
            input = <Input type="date" value={str} onChange={(e) => onChange(e.target.value)} />;
        } else if ((typeof name === 'string' && LONG_TEXT_KEY.test(name)) || str.length > 60) {
            input = <Textarea rows={3} value={str} onChange={(e) => onChange(e.target.value)} />;
        } else {
            input = <Input value={str} onChange={(e) => onChange(e.target.value)} />;
        }
        body = (
            <div className="space-y-1.5">
                {label && <Label>{label}</Label>}
                {input}
            </div>
        );
    }

    if (!body) return null;
    return (
        <div ref={ref} data-prop-path={pathKey(path)} className={focusRing(focused)}>
            {body}
        </div>
    );
};

const Fields = ({
    blockType,
    value,
    onChange,
    path,
}: {
    blockType: string;
    value: Record<string, unknown>;
    onChange: (next: Record<string, unknown>) => void;
    path: PropPath;
}) => (
    <div className="space-y-4">
        {Object.entries(value).map(([key, v]) => (
            <Field
                key={key}
                blockType={blockType}
                name={key}
                value={v}
                path={[...path, key]}
                onChange={(next) => onChange(setIn(value, [key], next))}
            />
        ))}
    </div>
);

const GroupField = ({
    blockType,
    label,
    value,
    onChange,
    path,
}: {
    blockType: string;
    label: string;
    value: Record<string, unknown>;
    onChange: (next: unknown) => void;
    path: PropPath;
}) => {
    if (Object.keys(value).length === 0) return null;
    return (
        <fieldset className="space-y-3 rounded-md border border-neutral-200 p-3">
            <legend className="px-1 text-xs font-semibold text-neutral-600">{label}</legend>
            <Fields blockType={blockType} value={value} onChange={onChange} path={path} />
        </fieldset>
    );
};

const ListField = ({
    blockType,
    label,
    items,
    onChange,
    path,
    collections,
}: {
    blockType: string;
    label: string;
    items: unknown[];
    onChange: (next: unknown) => void;
    path: PropPath;
    collections: boolean;
}) => {
    const [open, setOpen] = useState<number | null>(null);
    const simple = collections || (items.length > 0 && items.every((i) => typeof i !== 'object' || i === null));

    // Click to edit: open the card that holds the clicked value.
    const { path: focusPath, nonce } = useContext(FocusContext);
    useEffect(() => {
        if (!focusPath) return;
        const own = pathKey(path);
        const prefix = own ? `${own}.` : '';
        if (!focusPath.startsWith(prefix)) return;
        const index = Number(focusPath.slice(prefix.length).split('.')[0]);
        if (Number.isInteger(index) && index >= 0 && index < items.length) setOpen(index);
    }, [focusPath, nonce]); // eslint-disable-line react-hooks/exhaustive-deps

    const move = (from: number, to: number) => {
        if (to < 0 || to >= items.length) return;
        const next = [...items];
        const [moved] = next.splice(from, 1);
        next.splice(to, 0, moved);
        onChange(next);
        if (open === from) setOpen(to);
    };
    const remove = (i: number) => {
        onChange(items.filter((_, idx) => idx !== i));
        setOpen(null);
    };
    const add = () => {
        const next = [...items, items.length ? blankLike(items[items.length - 1]) : ''];
        onChange(next);
        if (!simple) setOpen(next.length - 1);
    };

    const controls = (i: number) => (
        <div className="flex shrink-0 items-center gap-0.5">
            <Button type="button" variant="ghost" size="icon" className="size-7" aria-label="Move up" disabled={i === 0} onClick={() => move(i, i - 1)}>
                <ArrowUp className="size-3.5" />
            </Button>
            <Button type="button" variant="ghost" size="icon" className="size-7" aria-label="Move down" disabled={i === items.length - 1} onClick={() => move(i, i + 1)}>
                <ArrowDown className="size-3.5" />
            </Button>
            <Button type="button" variant="ghost" size="icon" className="size-7 text-red-600" aria-label="Remove" onClick={() => remove(i)}>
                <Trash className="size-3.5" />
            </Button>
        </div>
    );

    return (
        <div className="space-y-2">
            <div className="flex items-center justify-between">
                <Label>
                    {label} <span className="font-normal text-neutral-500">({items.length})</span>
                </Label>
                <Button type="button" size="sm" variant="outline" onClick={add}>
                    <Plus className="size-3" />
                    Add
                </Button>
            </div>

            {simple || items.length === 0
                ? items.map((item, i) => (
                      <SimpleRow key={i} path={[...path, i]}>
                          {collections ? (
                              <div className="min-w-0 flex-1">
                                  <CollectionPicker value={item == null ? '' : String(item)} onChange={(slug) => onChange(setIn(items, [i], slug))} />
                              </div>
                          ) : (
                              <Input
                                  className="flex-1"
                                  value={item == null ? '' : String(item)}
                                  onChange={(e) =>
                                      onChange(setIn(items, [i], typeof item === 'number' ? Number(e.target.value) : e.target.value))
                                  }
                              />
                          )}
                          {controls(i)}
                      </SimpleRow>
                  ))
                : items.map((item, i) => {
                      const isOpen = open === i;
                      const thumb =
                          item && typeof item === 'object'
                              ? Object.entries(item as Record<string, unknown>).find(([k, v]) => isImageKey(k, v) && v)?.[1]
                              : undefined;
                      return (
                          <div key={i} className="rounded-md border border-neutral-200">
                              <div className="flex items-center gap-2 px-2 py-1.5">
                                  <button
                                      type="button"
                                      className="flex min-w-0 flex-1 items-center gap-2 text-start text-sm"
                                      onClick={() => setOpen(isOpen ? null : i)}
                                      aria-expanded={isOpen}
                                  >
                                      {isOpen ? <CaretDown className="size-3.5 shrink-0" /> : <CaretRight className="size-3.5 shrink-0" />}
                                      {typeof thumb === 'string' && (
                                          <img src={thumb} alt="" className="size-8 shrink-0 rounded object-cover" />
                                      )}
                                      <span className="truncate">{itemTitle(item, i)}</span>
                                  </button>
                                  {controls(i)}
                              </div>
                              {isOpen && (
                                  <div className="border-t border-neutral-200 p-3">
                                      {item && typeof item === 'object' && !Array.isArray(item) ? (
                                          <Fields
                                              blockType={blockType}
                                              value={item as Record<string, unknown>}
                                              onChange={(next) => onChange(setIn(items, [i], next))}
                                              path={[...path, i]}
                                          />
                                      ) : (
                                          <Field
                                              blockType={blockType}
                                              name={i}
                                              value={item}
                                              path={[...path, i]}
                                              onChange={(next) => onChange(setIn(items, [i], next))}
                                          />
                                      )}
                                  </div>
                              )}
                          </div>
                      );
                  })}
        </div>
    );
};

const SimpleRow = ({ path, children }: { path: PropPath; children: React.ReactNode }) => {
    const { ref, focused } = useFocusTarget(path);
    return (
        <div ref={ref} data-prop-path={pathKey(path)} className={cn('flex items-center gap-1', focusRing(focused))}>
            {children}
        </div>
    );
};

export const GenericPropsEditor = ({
    componentId,
    blockType,
    props,
    onChange,
}: {
    componentId?: string;
    blockType: string;
    props: Record<string, unknown>;
    onChange: (next: Record<string, unknown>) => void;
}) => {
    const [focus, setFocus] = useState<{ path: string | null; nonce: number }>({ path: null, nonce: 0 });
    const propsRef = useRef(props);
    propsRef.current = props;

    useEffect(() => {
        if (!componentId) return;
        const apply = () => {
            const hint = takeFieldFocus(componentId);
            if (!hint) return;
            const found = findPropPath(propsRef.current, hint);
            if (found) setFocus((f) => ({ path: pathKey(found), nonce: f.nonce + 1 }));
        };
        apply();
        return onFieldFocusRequest(apply);
    }, [componentId]);

    // The ring fades after a moment; the field stays focused.
    useEffect(() => {
        if (!focus.path) return;
        const timer = setTimeout(() => setFocus((f) => ({ ...f, path: null })), 2000);
        return () => clearTimeout(timer);
    }, [focus.nonce]); // eslint-disable-line react-hooks/exhaustive-deps

    const ctx = useMemo(() => focus, [focus]);

    if (!props || Object.keys(props).length === 0) {
        return <p className="text-xs text-neutral-500">This section has nothing to edit. It fills itself from your shop.</p>;
    }
    return (
        <FocusContext.Provider value={ctx}>
            <Fields blockType={blockType} value={props} onChange={onChange} path={[]} />
        </FocusContext.Provider>
    );
};
