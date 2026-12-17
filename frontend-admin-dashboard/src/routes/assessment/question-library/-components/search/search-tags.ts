import type {
    LibrarySearchResult,
    SearchTagGroup,
    SearchTags,
    SearchTopic,
} from '../../-services/content-library-services';

export type TagGroup = SearchTagGroup | 'KIND';

const same = (a: string, b: string) => a.toLowerCase() === b.toLowerCase();

export const isPicked = (
    group: TagGroup,
    value: string,
    tags: SearchTags,
    detected: LibrarySearchResult['detected'] = []
) =>
    (tags[group] ?? []).some((picked) => same(picked, value)) ||
    detected.some((tag) => tag.group === group && same(tag.value, value));

/** The text without one phrase: how a tag that was read from the words is taken off. */
export const withoutPhrase = (text: string, phrase: string) => {
    const at = text.toLowerCase().indexOf(phrase.toLowerCase());
    if (at < 0) return text;
    return `${text.slice(0, at)} ${text.slice(at + phrase.length)}`.replace(/\s+/g, ' ').trim();
};

export const withTag = (tags: SearchTags, group: TagGroup, value: string): SearchTags => ({
    ...tags,
    [group]: [...(tags[group] ?? []), value],
});

export const withoutTag = (tags: SearchTags, group: TagGroup, value: string): SearchTags => ({
    ...tags,
    [group]: (tags[group] ?? []).filter((picked) => !same(picked, value)),
});

/** The tags that leave only one chapter: "NCERT › Class 10 › Science › Electricity". */
export const tagsOfTopic = (topic: SearchTopic): SearchTags => {
    const parts = topic.path.split(' › ');
    const number = /^Class (\d{1,2})$/i.exec(parts[1] ?? '')?.[1];
    return {
        BOARD: parts.slice(0, 1),
        ...(number ? { CLASS: [number] } : {}),
        TOPIC: [topic.name],
    };
};
