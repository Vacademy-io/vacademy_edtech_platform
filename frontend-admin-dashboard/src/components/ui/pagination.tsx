import * as React from 'react';
import { useTranslation } from 'react-i18next';
import { cn } from '@/lib/utils';
import { ButtonProps, buttonVariants } from '@/components/ui/button';
import { CaretLeft, CaretRight, DotsThree } from '@phosphor-icons/react';

const Pagination = ({ className, ...props }: React.ComponentProps<'nav'>) => (
    <nav
        role="navigation"
        aria-label="pagination"
        className={cn('mx-auto flex w-full justify-center', className)}
        {...props}
    />
);
Pagination.displayName = 'Pagination';

const PaginationContent = React.forwardRef<HTMLUListElement, React.ComponentProps<'ul'>>(
    ({ className, ...props }, ref) => (
        <ul ref={ref} className={cn('flex flex-row items-center gap-1', className)} {...props} />
    )
);
PaginationContent.displayName = 'PaginationContent';

const PaginationItem = React.forwardRef<HTMLLIElement, React.ComponentProps<'li'>>(
    ({ className, ...props }, ref) => <li ref={ref} className={cn('', className)} {...props} />
);
PaginationItem.displayName = 'PaginationItem';

type PaginationLinkProps = {
    isActive?: boolean;
} & Pick<ButtonProps, 'size'> &
    React.ComponentProps<'a'>;

// Used without an href (the page changes in place), so it needs a button's role and keys.
const pressAsButton = (event: React.KeyboardEvent<HTMLAnchorElement>) => {
    if (event.key !== 'Enter' && event.key !== ' ') return;
    event.preventDefault();
    event.currentTarget.click();
};

const PaginationLink = ({ className, isActive, size = 'icon', ...props }: PaginationLinkProps) => (
    <a
        {...(props.href ? {} : { role: 'button', tabIndex: 0, onKeyDown: pressAsButton })}
        aria-current={isActive ? 'page' : undefined}
        className={cn(
            buttonVariants({ variant: 'ghost', size }),
            'h-8 min-w-8 text-body font-medium tabular-nums text-neutral-600',
            size === 'icon' && 'w-auto px-1.5',
            isActive && 'bg-neutral-100 font-semibold text-neutral-900',
            className
        )}
        {...props}
    />
);
PaginationLink.displayName = 'PaginationLink';

type PaginationStepProps = React.ComponentProps<typeof PaginationLink> & {
    compactOnPhone?: boolean;
};

const PaginationPrevious = ({ className, compactOnPhone, ...props }: PaginationStepProps) => {
    const { t } = useTranslation('designSystem');
    return (
        <PaginationLink
            aria-label={t('pagination.previousPage')}
            size="default"
            className={cn('gap-1 pe-3 ps-2', compactOnPhone && 'px-2 sm:pe-3 sm:ps-2', className)}
            {...props}
        >
            <CaretLeft className="size-4 rtl:rotate-180" />
            <span className={compactOnPhone ? 'hidden sm:inline' : undefined}>
                {t('pagination.previous')}
            </span>
        </PaginationLink>
    );
};
PaginationPrevious.displayName = 'PaginationPrevious';

const PaginationNext = ({ className, compactOnPhone, ...props }: PaginationStepProps) => {
    const { t } = useTranslation('designSystem');
    return (
        <PaginationLink
            aria-label={t('pagination.nextPage')}
            size="default"
            className={cn('gap-1 pe-2 ps-3', compactOnPhone && 'px-2 sm:pe-2 sm:ps-3', className)}
            {...props}
        >
            <span className={compactOnPhone ? 'hidden sm:inline' : undefined}>
                {t('pagination.next')}
            </span>
            <CaretRight className="size-4 rtl:rotate-180" />
        </PaginationLink>
    );
};
PaginationNext.displayName = 'PaginationNext';

const PaginationEllipsis = ({ className, ...props }: React.ComponentProps<'span'>) => (
    <span
        aria-hidden
        className={cn('flex size-8 items-center justify-center text-neutral-500', className)}
        {...props}
    >
        <DotsThree className="size-4" />
    </span>
);
PaginationEllipsis.displayName = 'PaginationEllipsis';

export {
    Pagination,
    PaginationContent,
    PaginationLink,
    PaginationItem,
    PaginationPrevious,
    PaginationNext,
    PaginationEllipsis,
};
