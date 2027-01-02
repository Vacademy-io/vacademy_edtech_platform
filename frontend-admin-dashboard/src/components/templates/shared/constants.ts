export const TEMPLATE_TYPE_CONFIG = {
    marketing: {
        label: 'Marketing',
        color: '#3B82F6',
        badgeClass: 'bg-neutral-100 text-neutral-700',
    },
    utility: {
        label: 'Utility',
        color: '#F59E0B',
        badgeClass: 'bg-neutral-100 text-neutral-700',
    },
    transactional: {
        label: 'Transactional',
        color: '#8B5CF6',
        badgeClass: 'bg-neutral-100 text-neutral-700',
    },
} as const;

export const STATUS_CONFIG = {
    draft: {
        label: 'Draft',
        color: 'bg-neutral-100 text-neutral-700',
    },
    active: {
        label: 'Active',
        color: 'bg-success-50 text-success-700',
    },
    inactive: {
        label: 'Inactive',
        color: 'bg-danger-50 text-danger-700',
    },
} as const;

export const TEMPLATE_TYPE_KEYWORDS = {
    marketing: ['welcome', 'enrollment', 'promotion', 'offer', 'newsletter'],
    utility: ['assignment', 'reminder', 'notification', 'update', 'alert'],
    transactional: ['certificate', 'completion', 'receipt', 'confirmation', 'invoice'],
} as const;

export const DATE_FORMAT_OPTIONS = {
    year: 'numeric',
    month: 'short',
    day: 'numeric',
} as const;
