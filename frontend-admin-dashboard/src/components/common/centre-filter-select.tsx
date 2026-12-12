import { useMemo } from 'react';
import SelectChips, { type SelectOption } from '@/components/design-system/SelectChips';
import {
    NO_CENTRE_FILTER_VALUE,
    useInstituteCentres,
} from '@/routes/financial-management/manage-finances/-hooks/useInstituteCentres';
import { isUserAdmin } from '@/utils/userDetails';

/**
 * Picks the centres (sub-orgs) a payment screen shows. Renders nothing for an institute without
 * centres, and nothing for someone who can only see one: there is nothing to choose between.
 * "Head office" (records of no centre) is offered to admins only, since centre staff never see it.
 */
export function CentreFilterSelect({
    selected,
    onChange,
    className = 'w-56',
}: {
    selected: SelectOption[];
    onChange: (centres: SelectOption[]) => void;
    className?: string;
}) {
    const { centres, centreTerm } = useInstituteCentres();
    const isAdmin = isUserAdmin();
    const options = useMemo<SelectOption[]>(() => {
        const list = centres.map((centre) => ({ value: centre.id, label: centre.name }));
        return isAdmin && list.length > 0
            ? [...list, { value: NO_CENTRE_FILTER_VALUE, label: 'Head office' }]
            : list;
    }, [centres, centreTerm, isAdmin]);

    if (options.length < 2) return null;
    return (
        <SelectChips
            options={options}
            selected={selected}
            onChange={onChange}
            placeholder={`Every ${centreTerm.toLowerCase()}`}
            multiSelect
            clearable
            className={className}
        />
    );
}
