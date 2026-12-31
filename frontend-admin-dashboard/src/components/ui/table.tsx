import * as React from 'react';

import { cn } from '@/lib/utils';

interface TableProps extends React.HTMLAttributes<HTMLTableElement> {
    /** Smaller text and rows, for dialogs and side panels. */
    compact?: boolean;
    /** Inside a card: the first column lines up with the card's title. */
    flush?: boolean;
    /** No scroll box of its own: the parent scrolls, so a sticky heading row stays in view. */
    bare?: boolean;
}

const Table = React.forwardRef<HTMLTableElement, TableProps>(
    ({ className, compact, flush, bare, ...props }, ref) => {
        const table = (
            <table
                ref={ref}
                className={cn(
                    'w-full caption-bottom text-sm',
                    compact &&
                        'text-caption [&_td]:px-2 [&_td]:py-1.5 [&_th]:h-8 [&_th]:px-2 [&_th]:py-1',
                    compact && flush && '[&_tr>*:first-child]:ps-3 [&_tr>*:last-child]:pe-3',
                    className
                )}
                {...props}
            />
        );
        if (bare) return table;
        return (
            <div className={cn('relative z-0 overflow-auto', flush ? '-mx-3' : 'w-full')}>
                {table}
            </div>
        );
    }
);
Table.displayName = 'Table';

const TableHeader = React.forwardRef<
    HTMLTableSectionElement,
    React.HTMLAttributes<HTMLTableSectionElement>
>(({ className, ...props }, ref) => (
    <thead
        ref={ref}
        className={cn('[&_tr:hover]:bg-transparent [&_tr]:border-b', className)}
        {...props}
    />
));
TableHeader.displayName = 'TableHeader';

const TableBody = React.forwardRef<
    HTMLTableSectionElement,
    React.HTMLAttributes<HTMLTableSectionElement>
>(({ className, ...props }, ref) => (
    <tbody ref={ref} className={cn('[&_tr:last-child]:border-0', className)} {...props} />
));
TableBody.displayName = 'TableBody';

const TableFooter = React.forwardRef<
    HTMLTableSectionElement,
    React.HTMLAttributes<HTMLTableSectionElement>
>(({ className, ...props }, ref) => (
    <tfoot
        ref={ref}
        className={cn('border-t bg-neutral-50 font-semibold [&>tr]:last:border-b-0', className)}
        {...props}
    />
));
TableFooter.displayName = 'TableFooter';

const TableRow = React.forwardRef<HTMLTableRowElement, React.HTMLAttributes<HTMLTableRowElement>>(
    ({ className, ...props }, ref) => (
        <tr
            ref={ref}
            className={cn(
                'group/row border-b transition-colors hover:bg-neutral-50 data-[state=selected]:bg-primary-50',
                className
            )}
            {...props}
        />
    )
);
TableRow.displayName = 'TableRow';

const TableHead = React.forwardRef<
    HTMLTableCellElement,
    React.ThHTMLAttributes<HTMLTableCellElement>
>(({ className, ...props }, ref) => (
    <th
        ref={ref}
        className={cn(
            'h-10 px-3 text-start align-middle text-caption font-medium text-neutral-600 [&:has([role=checkbox])]:pe-0 [&>[role=checkbox]]:translate-y-[2px]',
            className
        )}
        {...props}
    />
));
TableHead.displayName = 'TableHead';

const TableCell = React.forwardRef<
    HTMLTableCellElement,
    React.TdHTMLAttributes<HTMLTableCellElement>
>(({ className, ...props }, ref) => (
    <td
        ref={ref}
        className={cn(
            'px-3 py-2.5 align-middle tabular-nums text-neutral-800 [&:has([role=checkbox])]:pe-0 [&>[role=checkbox]]:translate-y-[2px]',
            className
        )}
        {...props}
    />
));
TableCell.displayName = 'TableCell';

const TableCaption = React.forwardRef<
    HTMLTableCaptionElement,
    React.HTMLAttributes<HTMLTableCaptionElement>
>(({ className, ...props }, ref) => (
    <caption ref={ref} className={cn('mt-4 text-sm text-muted-foreground', className)} {...props} />
));
TableCaption.displayName = 'TableCaption';

export { Table, TableHeader, TableBody, TableFooter, TableHead, TableRow, TableCell, TableCaption };
