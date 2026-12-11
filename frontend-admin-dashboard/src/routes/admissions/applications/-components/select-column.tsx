import type { ColumnDef } from '@tanstack/react-table';
import { Checkbox } from '@/components/ui/checkbox';

/** A tick box per row, and one for everything on the page that can be picked. */
export function selectColumn<T>({
    rows,
    idOf,
    canPick,
    chosen,
    onChange,
    label,
}: {
    rows: T[];
    idOf: (row: T) => string;
    canPick: (row: T) => boolean;
    chosen: string[];
    onChange: (ids: string[]) => void;
    /** No row = the box for everything. */
    label: (row?: T) => string;
}): ColumnDef<T> {
    const pickable = rows.filter(canPick).map(idOf);
    const all = pickable.length > 0 && pickable.every((id) => chosen.includes(id));
    return {
        id: 'select',
        size: 48,
        enableResizing: false,
        header: () => (
            <Checkbox
                checked={all}
                disabled={pickable.length === 0}
                aria-label={label()}
                onCheckedChange={() => onChange(all ? [] : pickable)}
            />
        ),
        cell: ({ row }) => {
            const id = idOf(row.original);
            return (
                <Checkbox
                    checked={chosen.includes(id)}
                    disabled={!canPick(row.original)}
                    aria-label={label(row.original)}
                    onCheckedChange={(on) =>
                        onChange(on ? [...chosen, id] : chosen.filter((x) => x !== id))
                    }
                />
            );
        },
    };
}
