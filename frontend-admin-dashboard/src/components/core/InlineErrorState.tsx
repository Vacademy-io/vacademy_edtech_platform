import { WarningCircle } from '@phosphor-icons/react';

interface Props {
    message?: string;
}

export function InlineErrorState({ message = 'Something went wrong' }: Props) {
    return (
        <div className="flex items-center gap-2 rounded-lg border border-danger-200 bg-danger-50 px-4 py-3 text-body text-danger-700">
            <WarningCircle size={16} className="shrink-0" />
            <span>{message}</span>
        </div>
    );
}
