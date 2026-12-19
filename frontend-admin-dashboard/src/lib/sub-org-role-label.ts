import {
    getTerminology,
    getTerminologyPlural,
} from '@/components/common/layout-container/sidebar/utils';
import { OtherTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';

/**
 * Label for a Sub-Org role term, as set in Naming Settings.
 *
 * The singular box is used when the admin changed it. Admins often fill only the
 * plural box for these role labels (Vet Education saved "Practice Staff" and
 * "Practice Admin" there and left the singular at the default), so a changed
 * plural is used next, rather than showing the default name.
 *
 * The plural is read in both cached shapes: the raw backend list from login
 * (a separate "<key>_plural" row) and the Naming Settings page's list
 * (customPluralValue on the term's own row).
 */
const resolveRoleTerm = (
    key: OtherTerms.SubOrgMember | OtherTerms.SubOrgAdmin,
    systemValue: string
): string => {
    const singular = getTerminology(key, systemValue);
    if (singular && singular !== systemValue) return singular;

    const plural = getTerminology(`${key}_plural`, '') || getTerminologyPlural(key, '');
    if (plural && plural !== `${systemValue}s`) return plural;

    return singular || systemValue;
};

export const getSubOrgAdminLabel = (): string =>
    resolveRoleTerm(OtherTerms.SubOrgAdmin, SystemTerms.SubOrgAdmin);

export const getSubOrgMemberLabel = (): string =>
    resolveRoleTerm(OtherTerms.SubOrgMember, SystemTerms.SubOrgMember);
