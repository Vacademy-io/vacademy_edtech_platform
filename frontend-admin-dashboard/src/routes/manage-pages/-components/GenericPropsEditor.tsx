import { useState } from 'react';
import { Plus, Trash, CaretDown, CaretRight, ArrowUp, ArrowDown } from '@phosphor-icons/react';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Switch } from '@/components/ui/switch';
import { Textarea } from '@/components/ui/textarea';
import { Button } from '@/components/ui/button';
import { ImageUploadField } from './ImageUploadField';
import type { ImageSlotId } from '../-utils/image-slots';

/**
 * Property editor for blocks that have no hand-written editor (all Commerce
 * blocks, and anything new). It reads the block's own props and picks a
 * field per value:
 *  - image keys → upload + crop (ImageUploadField), URL box still there
 *  - long text keys → multi-line box
 *  - dates → date picker
 *  - booleans → switch
 *  - objects → a titled group
 *  - lists → cards you can add, remove and reorder
 */

type Path = (string | number)[];

const IMAGE_KEY = /^(image|imageMobile|src|avatar|logo|icon|photo|thumbnail|backgroundImage|bgImage|cover|coverImage|art)$/i;
const LONG_TEXT_KEY = /^(text|description|quote|excerpt|answer|body|consentText|successText|message|whatsappMessage|note|updatedNote|subtitle|bio|content)$/i;
const DATE_VALUE = /^\d{4}-\d{2}-\d{2}$/;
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

const setIn = (root: any, path: Path, value: unknown): any => {
    if (path.length === 0) return value;
    const [head, ...rest] = path;
    const base = Array.isArray(root) ? [...root] : { ...(root || {}) };
    (base as any)[head as any] = setIn(root?.[head as any], rest, value);
    return base;
};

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

interface FieldProps {
    blockType: string;
    name: string | number;
    value: unknown;
    onChange: (next: unknown) => void;
    depth: number;
}

const Field = ({ blockType, name, value, onChange, depth }: FieldProps) => {
    const label = typeof name === 'string' ? humanize(name) : `Item ${name + 1}`;

    if (isImageKey(name, value)) {
        return (
            <ImageUploadField
                label={label}
                value={(value as string) || ''}
                onChange={(url) => onChange(url)}
                slot={slotFor(blockType, String(name))}
                aiKind="photo"
            />
        );
    }

    if (typeof value === 'boolean') {
        return (
            <div className="flex items-center justify-between gap-3">
                <Label>{label}</Label>
                <Switch checked={value} onCheckedChange={(c) => onChange(c)} />
            </div>
        );
    }

    if (typeof value === 'number') {
        return (
            <div className="space-y-1.5">
                <Label>{label}</Label>
                <Input
                    type="number"
                    value={Number.isFinite(value) ? value : ''}
                    onChange={(e) => onChange(e.target.value === '' ? 0 : Number(e.target.value))}
                />
            </div>
        );
    }

    if (typeof value === 'string' || value == null) {
        const str = value ?? '';
        if (typeof name === 'string' && DATE_KEY.test(name) && (str === '' || DATE_VALUE.test(str))) {
            return (
                <div className="space-y-1.5">
                    <Label>{label}</Label>
                    <Input type="date" value={str} onChange={(e) => onChange(e.target.value)} />
                </div>
            );
        }
        const long = (typeof name === 'string' && LONG_TEXT_KEY.test(name)) || str.length > 60;
        return (
            <div className="space-y-1.5">
                {typeof name === 'string' && <Label>{label}</Label>}
                {long ? (
                    <Textarea rows={3} value={str} onChange={(e) => onChange(e.target.value)} />
                ) : (
                    <Input value={str} onChange={(e) => onChange(e.target.value)} />
                )}
            </div>
        );
    }

    if (Array.isArray(value)) {
        return <ListField blockType={blockType} label={label} items={value} onChange={onChange} depth={depth} />;
    }

    if (typeof value === 'object') {
        return (
            <GroupField
                blockType={blockType}
                label={label}
                value={value as Record<string, unknown>}
                onChange={onChange}
                depth={depth}
            />
        );
    }

    return null;
};

const Fields = ({
    blockType,
    value,
    onChange,
    depth,
}: {
    blockType: string;
    value: Record<string, unknown>;
    onChange: (next: Record<string, unknown>) => void;
    depth: number;
}) => (
    <div className="space-y-4">
        {Object.entries(value).map(([key, v]) => (
            <Field
                key={key}
                blockType={blockType}
                name={key}
                value={v}
                depth={depth + 1}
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
    depth,
}: {
    blockType: string;
    label: string;
    value: Record<string, unknown>;
    onChange: (next: unknown) => void;
    depth: number;
}) => {
    if (Object.keys(value).length === 0) return null;
    return (
        <fieldset className="space-y-3 rounded-md border border-neutral-200 p-3">
            <legend className="px-1 text-xs font-semibold text-neutral-600">{label}</legend>
            <Fields blockType={blockType} value={value} onChange={onChange} depth={depth} />
        </fieldset>
    );
};

const ListField = ({
    blockType,
    label,
    items,
    onChange,
    depth,
}: {
    blockType: string;
    label: string;
    items: unknown[];
    onChange: (next: unknown) => void;
    depth: number;
}) => {
    const [open, setOpen] = useState<number | null>(null);
    const simple = items.length > 0 && items.every((i) => typeof i !== 'object' || i === null);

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
                    <Plus className="me-1 size-3" />
                    Add
                </Button>
            </div>

            {simple || items.length === 0
                ? items.map((item, i) => (
                      <div key={i} className="flex items-center gap-1">
                          <Input
                              className="flex-1"
                              value={item == null ? '' : String(item)}
                              onChange={(e) =>
                                  onChange(setIn(items, [i], typeof item === 'number' ? Number(e.target.value) : e.target.value))
                              }
                          />
                          {controls(i)}
                      </div>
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
                                              depth={depth}
                                          />
                                      ) : (
                                          <Field
                                              blockType={blockType}
                                              name={i}
                                              value={item}
                                              depth={depth}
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

export const GenericPropsEditor = ({
    blockType,
    props,
    onChange,
}: {
    blockType: string;
    props: Record<string, unknown>;
    onChange: (next: Record<string, unknown>) => void;
}) => {
    if (!props || Object.keys(props).length === 0) {
        return <p className="text-xs text-neutral-500">This section has nothing to edit. It fills itself from your shop.</p>;
    }
    return <Fields blockType={blockType} value={props} onChange={onChange} depth={0} />;
};
