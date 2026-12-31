import type { TFunction } from 'i18next';
import { ColumnDef } from '@tanstack/react-table';
import { PackageSessionDTO } from '../-types/package-types';
import { StatusChips } from '@/components/design-system/chips';
import { removeDefaultPrefix } from '@/utils/helpers/removeDefaultPrefix';
import { ColumnWidthConfig } from '@/components/design-system/utils/constants/table-layout';
import { getTerminology } from '@/components/common/layout-container/sidebar/utils';
import { ContentTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { formatDate } from '@/lib/formatters';

interface PackageTableColumnsProps {
    onPackageClick: (packageData: { id: string; name: string }) => void;
    /** From `useTranslation('adminPackageManagement')`. */
    t: TFunction;
}

const NOTHING = <span className="text-neutral-500">—</span>;

/** Names a person did not choose ("default") are left out. */
const nameOf = (name: string | null | undefined) => {
    const clean = name ? removeDefaultPrefix(name).trim() : '';
    return clean && clean.toLowerCase() !== 'default' ? clean : null;
};

export const getPackageTableColumns = ({
    onPackageClick,
    t,
}: PackageTableColumnsProps): ColumnDef<PackageSessionDTO>[] => [
    {
        id: 'package_name',
        accessorKey: 'package_dto.package_name',
        header: getTerminology(ContentTerms.Package, SystemTerms.Package),
        cell: ({ row }) => {
            const { id, package_name } = row.original.package_dto ?? {};
            const name = removeDefaultPrefix(package_name ?? '');
            return (
                <button
                    type="button"
                    onClick={() => onPackageClick({ id: id ?? '', name })}
                    className="text-start font-medium text-neutral-900 transition-colors hover:text-primary-600"
                >
                    {name || NOTHING}
                </button>
            );
        },
        size: 250,
    },
    {
        id: 'level_name',
        accessorKey: 'level.level_name',
        header: getTerminology(ContentTerms.Level, SystemTerms.Level),
        cell: ({ row }) => nameOf(row.original.level?.level_name) ?? NOTHING,
        size: 150,
    },
    {
        id: 'session_name',
        accessorKey: 'session.session_name',
        header: getTerminology(ContentTerms.Session, SystemTerms.Session),
        cell: ({ row }) => nameOf(row.original.session?.session_name) ?? NOTHING,
        size: 120,
    },
    {
        id: 'status',
        accessorKey: 'status',
        header: t('table.status'),
        cell: ({ row }) => {
            const status = row.original.status || 'INACTIVE';
            const mappedStatus = status === 'HIDDEN' ? 'INACTIVE' : status;
            return <StatusChips status={mappedStatus as 'ACTIVE' | 'INACTIVE' | 'TERMINATED'} />;
        },
        size: 100,
    },
    {
        id: 'read_time',
        accessorKey: 'read_time_in_minutes',
        header: t('table.readTime'),
        cell: ({ row }) => {
            const readTime = row.original.read_time_in_minutes || 0;
            if (readTime === 0) return NOTHING;
            const hours = Math.floor(readTime / 60);
            const minutes = Math.round(readTime % 60);
            return (
                <span className="whitespace-nowrap">
                    {hours > 0
                        ? t('table.hours', { hours, minutes })
                        : t('table.minutes', { minutes })}
                </span>
            );
        },
        size: 110,
    },
    {
        id: 'start_time',
        accessorKey: 'start_time',
        header: t('table.startDate'),
        cell: ({ row }) => {
            const startTime = row.original.start_time;
            if (!startTime) return NOTHING;
            return <span className="whitespace-nowrap">{formatDate(startTime)}</span>;
        },
        size: 120,
    },
    {
        id: 'group',
        accessorKey: 'group.group_name',
        header: t('table.group'),
        cell: ({ row }) => row.original.group?.group_name || NOTHING,
        size: 120,
    },
    {
        id: 'course_depth',
        accessorKey: 'package_dto.course_depth',
        header: t('table.depth'),
        cell: ({ row }) => row.original.package_dto?.course_depth ?? NOTHING,
        size: 80,
    },
    {
        id: 'tags',
        accessorKey: 'package_dto.tags',
        header: t('table.tags'),
        cell: ({ row }) => {
            const tags = row.original.package_dto?.tags || [];
            if (tags.length === 0) return NOTHING;
            const more = tags.length - 2;
            return (
                <span title={tags.join(', ')}>
                    {tags.slice(0, 2).join(', ')}
                    {more > 0 && <span className="text-neutral-500"> +{more}</span>}
                </span>
            );
        },
        size: 150,
    },
    {
        id: 'published',
        accessorKey: 'package_dto.is_course_published_to_catalaouge',
        header: t('table.published'),
        cell: ({ row }) =>
            row.original.package_dto?.is_course_published_to_catalaouge
                ? t('table.yes')
                : t('table.no'),
        size: 100,
    },
];

export const PACKAGE_TABLE_COLUMN_WIDTHS: ColumnWidthConfig = {
    package_name: 'min-w-[250px]',
    level_name: 'min-w-[150px]',
    session_name: 'min-w-[120px]',
    status: 'min-w-[100px]',
    read_time: 'min-w-[110px]',
    start_time: 'min-w-[120px]',
    group: 'min-w-[120px]',
    course_depth: 'min-w-[80px]',
    tags: 'min-w-[150px]',
    published: 'min-w-[100px]',
};
