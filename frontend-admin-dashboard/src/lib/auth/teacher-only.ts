/**
 * Whether a user's roles in an institute make them a teacher for the edit rules: they hold
 * TEACHER, not ADMIN, and no other staff role. A teacher who was also given COUNSELLOR, CONTENT
 * CREATOR or any custom role keeps what that role allowed, so the rules do not apply to them.
 * Learner roles do not count as staff roles. The server applies the same test.
 */
const LEARNER_ROLES = new Set(['STUDENT', 'LEARNER', 'PARENT', 'GUARDIAN']);

export const isTeacherOnlyRoles = (roles: readonly string[] | undefined | null): boolean => {
    const upper = (roles ?? []).map((r) => String(r).toUpperCase());
    return (
        upper.includes('TEACHER') &&
        !upper.includes('ADMIN') &&
        upper.every((r) => r === 'TEACHER' || LEARNER_ROLES.has(r))
    );
};
