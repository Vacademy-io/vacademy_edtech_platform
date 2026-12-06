import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { SEED_BATCH_STRUCTURE } from '@/constants/urls';
import { getInstituteId } from '@/constants/helper';

export interface SeedBatchStructureResult {
    seeded: string[];
    skipped: string[];
}

/**
 * Gives each batch its OWN empty DEFAULT structure for the course depth (subject; +module for
 * depth 3; +module+chapter for depth 2). Batches that already have a subject are skipped, so it
 * is safe to call for every batch of a course. Never link one DEFAULT chain to several batches:
 * modules (depth 4) and slides (depth 2) would then show in all of them.
 */
export const seedBatchStructure = async (
    packageSessionIds: string[] | string,
    instituteId: string = getInstituteId() ?? ''
): Promise<SeedBatchStructureResult> => {
    const ids = (Array.isArray(packageSessionIds) ? packageSessionIds : packageSessionIds.split(','))
        .map((id) => id.trim())
        .filter(Boolean);
    if (ids.length === 0) return { seeded: [], skipped: [] };
    const response = await authenticatedAxiosInstance.post<SeedBatchStructureResult>(
        `${SEED_BATCH_STRUCTURE}/${instituteId}`,
        { package_session_ids: ids }
    );
    return response.data;
};
