import { Icon, CheckCircle, XCircle, WarningCircle } from '@phosphor-icons/react';
import { ActivityStatus } from '../types/chips-types';
import type { StatusTone } from '../../status-chips';

export const ActivityStatusData: Record<
    ActivityStatus,
    {
        icon: Icon;
        tone: StatusTone;
        color: {
            bg: string;
            icon: string;
        };
    }
> = {
    Attempted: {
        icon: CheckCircle,
        tone: 'success',
        color: {
            bg: 'bg-success-50',
            icon: 'text-success-600',
        },
    },
    'Not Attempted': {
        icon: XCircle,
        tone: 'neutral',
        color: {
            bg: 'bg-neutral-100',
            icon: 'text-neutral-600',
        },
    },
    active: {
        icon: CheckCircle,
        tone: 'success',
        color: {
            bg: 'bg-success-50',
            icon: 'text-success-600',
        },
    },
    success: {
        icon: CheckCircle,
        tone: 'success',
        color: {
            bg: 'bg-success-50',
            icon: 'text-success-600',
        },
    },
    inactive: {
        icon: XCircle,
        tone: 'neutral',
        color: {
            bg: 'bg-neutral-100',
            icon: 'text-neutral-600',
        },
    },
    pending: {
        icon: WarningCircle,
        tone: 'warning',
        color: {
            bg: 'bg-warning-100',
            icon: 'text-warning-600',
        },
    },
    error: {
        icon: XCircle,
        tone: 'danger',
        color: {
            bg: 'bg-danger-100',
            icon: 'text-danger-600',
        },
    },
    LIVE: {
        icon: CheckCircle,
        tone: 'success',
        color: {
            bg: 'bg-success-50',
            icon: 'text-success-600',
        },
    },
    ongoing: {
        icon: CheckCircle,
        tone: 'success',
        color: {
            bg: 'bg-success-50',
            icon: 'text-success-600',
        },
    },
    ENDED: {
        icon: XCircle,
        tone: 'neutral',
        color: {
            bg: 'bg-neutral-100',
            icon: 'text-neutral-600',
        },
    },
    PENDING: {
        icon: WarningCircle,
        tone: 'warning',
        color: {
            bg: 'bg-warning-100',
            icon: 'text-warning-600',
        },
    },
    evaluated: {
        icon: CheckCircle,
        tone: 'success',
        color: {
            bg: 'bg-success-50',
            icon: 'text-success-600',
        },
    },
    evaluating: {
        icon: WarningCircle,
        tone: 'warning',
        color: {
            bg: 'bg-warning-100',
            icon: 'text-warning-600',
        },
    },
    PAID: {
        icon: CheckCircle,
        tone: 'success',
        color: {
            bg: 'bg-success-50',
            icon: 'text-success-600',
        },
    },
    PAYMENT_PENDING: {
        icon: WarningCircle,
        tone: 'warning',
        color: {
            bg: 'bg-warning-100',
            icon: 'text-warning-600',
        },
    },
    DRAFT: {
        icon: WarningCircle,
        tone: 'neutral',
        color: {
            bg: 'bg-neutral-100',
            icon: 'text-neutral-600',
        },
    },
    PUBLISHED: {
        icon: CheckCircle,
        tone: 'success',
        color: {
            bg: 'bg-success-50',
            icon: 'text-success-600',
        },
    },
    DELETED: {
        icon: XCircle,
        tone: 'danger',
        color: {
            bg: 'bg-danger-100',
            icon: 'text-danger-600',
        },
    },
    ARCHIVED: {
        icon: XCircle,
        tone: 'neutral',
        color: {
            bg: 'bg-neutral-100',
            icon: 'text-neutral-600',
        },
    },
    COMPLETED: {
        icon: CheckCircle,
        tone: 'success',
        color: {
            bg: 'bg-success-50',
            icon: 'text-success-600',
        },
    },
    UNPUBLISHED: {
        icon: WarningCircle,
        tone: 'neutral',
        color: {
            bg: 'bg-neutral-100',
            icon: 'text-neutral-600',
        },
    },
    TERMINATED: {
        icon: XCircle,
        tone: 'danger',
        color: {
            bg: 'bg-danger-100',
            icon: 'text-danger-600',
        },
    },
};
