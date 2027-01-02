import { Initials } from '@/components/design-system/initials';
import { cn } from '@/lib/utils';

const SIZE_CLASSES = {
    sm: 'size-6 text-2xs',
    md: 'size-9',
    lg: 'size-11 text-body',
} as const;

interface LeadAvatarProps {
    name?: string | null;
    size?: keyof typeof SIZE_CLASSES;
    className?: string;
}

/** A lead or a counsellor without a photo: the house initials in the three sizes leads use. */
export function LeadAvatar({ name, size = 'md', className }: LeadAvatarProps) {
    return <Initials name={name} className={cn(SIZE_CLASSES[size], className)} />;
}
