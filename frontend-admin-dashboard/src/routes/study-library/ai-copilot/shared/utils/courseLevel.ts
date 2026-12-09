/**
 * The level pickers in AI course creation list the institute's own levels. An
 * institute with none yet gets plain words ("beginner", "Advanced", ...): they
 * describe the learner for the AI, but no level row exists behind them.
 */
interface LevelOption {
    id: string;
    level_name: string;
}

const SKILL_WORDS = ['beginner', 'basic', 'intermediate', 'advanced'];

/** The picked value if it is a level the course can be created on, else undefined. */
export function resolveLevelId(
    picked: string | undefined,
    levels: LevelOption[]
): string | undefined {
    return levels.find((level) => level.id === picked)?.id;
}

/** How to describe the picked value to the AI. A level id means nothing to it. */
export function describeSkillLevel(
    picked: string | undefined,
    levels: LevelOption[]
): string | undefined {
    if (!picked || picked === 'DEFAULT') return undefined;
    const level = levels.find((option) => option.id === picked);
    if (level) return level.level_name;
    return SKILL_WORDS.includes(picked.toLowerCase()) ? picked : undefined;
}
