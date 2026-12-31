/**
 * The name to greet someone by: their first name, with a leading title kept in front of it.
 * "Dr. Meera Deshpande" is greeted as "Dr. Meera", never as "Dr." alone.
 */
const TITLES = new Set([
    'dr', 'prof', 'professor', 'mr', 'mrs', 'ms', 'miss', 'mx', 'shri', 'sri', 'smt', 'kum',
    'er', 'adv', 'ca', 'sir', 'madam', 'fr', 'rev', 'col', 'maj', 'capt', 'lt',
]);

export function greetingName(fullName: string | null | undefined): string {
    const words = (fullName ?? '').trim().split(/\s+/).filter(Boolean);
    if (words.length === 0) return '';
    const first = words[0] as string;
    const isTitle = TITLES.has(first.replace(/\.+$/, '').toLowerCase());
    if (!isTitle || words.length === 1) return first;
    return `${first} ${words[1]}`;
}
