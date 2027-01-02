export type IdentityField = 'fullName' | 'firstName' | 'lastName' | 'email' | 'phone';

const LABELS: Record<IdentityField, string[]> = {
  fullName: ['name', 'full name', 'fullname'],
  firstName: ['first name', 'firstname'],
  lastName: ['last name', 'lastname'],
  email: ['email'],
  phone: ['phone', 'mobile', 'mobile_number'],
};

const KEYS: Record<IdentityField, string> = {
  fullName: 'full_name',
  firstName: 'first_name',
  lastName: 'last_name',
  email: 'email',
  phone: 'phone_number',
};

/**
 * Which part of the learner's account a form field fills, if any. The label decides first: with
 * separate first and last names, "First Name" keeps the full_name key. The key decides for every
 * other label, since admins rename them ("Phone Number", "Work email").
 * Keys are "<name>" or "<name>_inst_<instituteId>".
 */
export const identityFieldOf = (label: string, key?: string | null): IdentityField | null => {
  const parts = Object.keys(LABELS) as IdentityField[];
  const name = label.trim().toLowerCase();
  const machineKey = key ?? '';
  return (
    parts.find((part) => LABELS[part].includes(name)) ??
    parts.find((part) => machineKey === KEYS[part] || machineKey.startsWith(`${KEYS[part]}_inst_`)) ??
    null
  );
};
