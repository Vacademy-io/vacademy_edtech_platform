import type { ReactNode } from 'react';
import { FileText, UploadSimple } from '@phosphor-icons/react';

/**
 * What a file area says inside its dashed frame: what to drop, then the formats or the limit.
 * Once a file is picked, its name and size.
 */
export const DropHint = ({
    children,
    hint,
    file,
}: {
    children: ReactNode;
    hint?: ReactNode;
    file?: { name: string; size: string } | null;
}) => {
    const Icon = file ? FileText : UploadSimple;
    return (
        <div className="flex flex-col items-center gap-2 px-4 py-6 text-center">
            <Icon size={24} className="text-neutral-500" aria-hidden />
            <p className="text-body font-medium text-neutral-900">{file ? file.name : children}</p>
            {(file || hint) && (
                <p className="text-caption text-neutral-500">{file ? file.size : hint}</p>
            )}
        </div>
    );
};
