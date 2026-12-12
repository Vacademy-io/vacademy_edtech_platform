import { describe, expect, it } from 'vitest';
import { describeSkillLevel, resolveLevelId } from './courseLevel';

const levels = [
    { id: 'DEFAULT', level_name: 'default' },
    { id: 'level-1', level_name: 'Class 10' },
];

describe('resolveLevelId', () => {
    it('keeps a level the institute has', () => {
        expect(resolveLevelId('level-1', levels)).toBe('level-1');
        expect(resolveLevelId('DEFAULT', levels)).toBe('DEFAULT');
    });

    it('drops the words offered to an institute without levels', () => {
        expect(resolveLevelId('beginner', [])).toBeUndefined();
        expect(resolveLevelId('Advanced', levels)).toBeUndefined();
    });

    it('drops a level of another institute and an empty pick', () => {
        expect(resolveLevelId('level-9', levels)).toBeUndefined();
        expect(resolveLevelId(undefined, levels)).toBeUndefined();
    });
});

describe('describeSkillLevel', () => {
    it('names a level instead of sending its id', () => {
        expect(describeSkillLevel('level-1', levels)).toBe('Class 10');
    });

    it('passes the plain words through', () => {
        expect(describeSkillLevel('beginner', [])).toBe('beginner');
        expect(describeSkillLevel('Basic', [])).toBe('Basic');
    });

    it('says nothing for the default level or an unknown id', () => {
        expect(describeSkillLevel('DEFAULT', levels)).toBeUndefined();
        expect(describeSkillLevel('level-9', levels)).toBeUndefined();
        expect(describeSkillLevel(undefined, levels)).toBeUndefined();
    });
});
