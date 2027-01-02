/**
 * Who can be picked for absence follow-up staff alerts: the institute's roles (platform roles plus
 * its own custom roles, as Teams shows them) and its active team members.
 */
import { useMemo } from 'react';
import { useQuery } from '@tanstack/react-query';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { GET_INSTITUTE_USERS } from '@/constants/urls';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { getAllRoles } from '@/routes/manage-custom-teams/-services/custom-team-services';
import {
    buildRoleOptions,
    type TeamRoleOption,
} from '@/routes/manage-institute/teams/-utils/team-helpers';

export interface StaffMember {
    id: string;
    name: string;
    email: string | null;
}

const PAGE_SIZE = 500;
const MAX_PAGES = 10;

async function fetchStaff(instituteId: string, roles: string[]): Promise<StaffMember[]> {
    const all: StaffMember[] = [];
    for (let page = 0; page < MAX_PAGES; page++) {
        const response = await authenticatedAxiosInstance({
            method: 'POST',
            url: GET_INSTITUTE_USERS,
            params: { instituteId, pageNumber: page, pageSize: PAGE_SIZE },
            data: { roles, status: ['ACTIVE'] },
        });
        const raw: Array<Record<string, unknown>> = Array.isArray(response.data)
            ? response.data
            : response.data?.content ?? [];
        for (const u of raw) {
            all.push({
                id: String(u.id),
                name: (u.full_name as string) || (u.email as string) || String(u.id),
                email: (u.email as string) || null,
            });
        }
        if (raw.length < PAGE_SIZE) break;
    }
    return Array.from(new Map(all.map((m) => [m.id, m])).values()).sort((a, b) =>
        a.name.localeCompare(b.name)
    );
}

export function useAbsenceStaffOptions() {
    const instituteId = getCurrentInstituteId() || '';
    const rolesQuery = useQuery({
        queryKey: ['TEAM_ROLES', instituteId],
        queryFn: getAllRoles,
        enabled: !!instituteId,
        staleTime: 5 * 60 * 1000,
    });
    const roleOptions = useMemo<TeamRoleOption[]>(
        () =>
            buildRoleOptions(
                Array.isArray(rolesQuery.data) ? rolesQuery.data : [],
                instituteId,
                () => true
            ),
        [rolesQuery.data, instituteId]
    );
    const roleNames = roleOptions.map((r) => r.name);
    const staffQuery = useQuery({
        queryKey: ['absence-followup-staff', instituteId, roleNames],
        queryFn: () => fetchStaff(instituteId, roleNames),
        enabled: !!instituteId && roleNames.length > 0,
        staleTime: 5 * 60 * 1000,
    });
    return {
        roleOptions,
        staff: staffQuery.data ?? [],
        isLoading: rolesQuery.isLoading || staffQuery.isLoading,
    };
}
