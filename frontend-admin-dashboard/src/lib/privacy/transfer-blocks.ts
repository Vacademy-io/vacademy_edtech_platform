import type { DataPrivacySettings } from '@/types/display-settings';

/**
 * Export and import are switched off separately. A role saved before the split carries only
 * `blockExportImport`, which stands for both until the new switches are saved.
 */
export function resolveTransferBlocks(settings: DataPrivacySettings | undefined) {
    const both = settings?.blockExportImport === true;
    const blockExport = (settings?.blockExport ?? both) === true;
    const blockImport = (settings?.blockImport ?? both) === true;
    return {
        blockExport,
        blockImport,
        // Kept in step so a tab still running the older app errs towards blocking.
        blockExportImport: blockExport || blockImport,
    };
}
