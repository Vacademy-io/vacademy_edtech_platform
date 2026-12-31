import { TagResponse } from '@/types/community/filters/types';
import { useFilterStore } from '../-store/useFilterOptions';
import { cn } from '@/lib/utils';

interface ChipProps {
    tag: TagResponse;
}

export function Chip({ tag }: ChipProps) {
    const { selectedChips, addSelectedChip, removeSelectedChip } = useFilterStore();
    const selected = selectedChips.some((chip) => chip.tagId === tag.tagId);
    return (
        <button
            type="button"
            aria-pressed={selected}
            onClick={() => (selected ? removeSelectedChip(tag.tagId) : addSelectedChip(tag))}
            className={cn(
                'rounded-full border px-3 py-1 text-body transition-colors',
                selected
                    ? 'border-primary-300 bg-primary-50 text-primary-700'
                    : 'border-neutral-200 text-neutral-700 hover:border-neutral-300 hover:bg-neutral-50'
            )}
        >
            {tag.tagName}
        </button>
    );
}
