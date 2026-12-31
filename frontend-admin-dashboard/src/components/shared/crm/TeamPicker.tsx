import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { fetchMyTeam } from '@/routes/counsellors/-services/counsellor-workbench-services';
import { listTeams } from '@/routes/manage-institute/teams/-services/org-team-services';
import { FilterSelect } from '@/components/design-system/filter-select';

interface TeamPickerProps {
    instituteId: string;
    value: string | undefined;
    onChange: (teamId: string | undefined) => void;
}

/**
 * Compact team-scope picker shared by the CRM analytics surfaces
 * (Sales Dashboard header, Reports Center filter bar).
 *
 * Resolves the caller's own team via GET /v1/counsellor-workbench/me/team.
 * Users without a team membership (e.g. a plain admin) get an empty DTO —
 * the picker hides entirely and the consuming page keeps its current
 * behavior (teamId = undefined).
 *
 * Team names for the caller's descendant teams come from the org-team list
 * endpoint; descendants whose names can't be resolved (e.g. the caller lacks
 * permission to list teams) are simply omitted, leaving "All my teams" +
 * the home team as the minimum option set.
 */
export function TeamPicker({ instituteId, value, onChange }: TeamPickerProps) {
    const { t } = useTranslation('crmPages');
    // Same query key the Counsellor Workbench uses so the cache is shared.
    const myTeamQuery = useQuery({
        queryKey: ['workbench-my-team', instituteId],
        enabled: !!instituteId,
        retry: false,
        staleTime: 5 * 60 * 1000,
        queryFn: () => fetchMyTeam(instituteId),
    });
    const myTeam = myTeamQuery.data;
    const myTeamId = myTeam?.team_id ?? null;

    const teamsQuery = useQuery({
        queryKey: ['org-teams', instituteId],
        enabled: !!instituteId && !!myTeamId,
        retry: false,
        staleTime: 5 * 60 * 1000,
        queryFn: () => listTeams(instituteId),
    });

    // Loading, failed, or caller has no team → no picker.
    if (!myTeamId) return null;

    const nameById = new Map((teamsQuery.data ?? []).map((team) => [team.id, team.name]));
    const descendantOptions = (myTeam?.descendant_team_ids ?? [])
        .filter((id) => id !== myTeamId)
        .map((id) => ({ id, name: nameById.get(id) }))
        .filter((o): o is { id: string; name: string } => !!o.name)
        .sort((a, b) => a.name.localeCompare(b.name));

    return (
        <FilterSelect
            label={t('teamPicker.allTeams')}
            ariaLabel={t('teamPicker.ariaLabel')}
            value={value ?? ''}
            onChange={(next) => onChange(next || undefined)}
            options={[
                {
                    value: myTeamId,
                    label: t('teamPicker.myTeamSuffix', {
                        name: myTeam?.team_name ?? t('teamPicker.myTeamFallback'),
                    }),
                },
                ...descendantOptions.map((o) => ({ value: o.id, label: o.name })),
            ]}
        />
    );
}
