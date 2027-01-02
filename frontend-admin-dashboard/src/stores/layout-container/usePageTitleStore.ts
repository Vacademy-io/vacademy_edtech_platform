import { create } from 'zustand';

/**
 * The title a page shows by itself (PageTitle), so the top bar does not say it a second time.
 *
 * Its own store, not part of useNavHeadingStore: pages read that one without a selector, and the
 * title reports its words after every render, so a page would render because of its own title.
 */
interface PageTitleState {
    /** The words of the title, or null when the page has none. */
    pageTitle: string | null;
    setPageTitle: (title: string | null) => void;
    /** That title is on screen, not scrolled away. */
    pageTitleInView: boolean;
    setPageTitleInView: (inView: boolean) => void;
    /** The top bar and the page say the same thing, so only one of the two may show. */
    titleRepeats: boolean;
    setTitleRepeats: (repeats: boolean) => void;
}

export const usePageTitleStore = create<PageTitleState>((set) => {
    // Given what it already holds, a setter tells nobody.
    const put = <K extends keyof PageTitleState>(key: K, value: PageTitleState[K]) =>
        set((state) => (Object.is(state[key], value) ? state : { ...state, [key]: value }));
    return {
        pageTitle: null,
        setPageTitle: (pageTitle) => put('pageTitle', pageTitle),
        pageTitleInView: false,
        setPageTitleInView: (pageTitleInView) => put('pageTitleInView', pageTitleInView),
        titleRepeats: false,
        setTitleRepeats: (titleRepeats) => put('titleRepeats', titleRepeats),
    };
});

/**
 * Whether the top bar's words and the page's title are the same name. A count or a word more
 * is still the same: "Lead lists" and "7 Lead lists".
 */
export const isSameTitle = (bar: string | null | undefined, title: string | null): boolean => {
    const plain = (text: string | null | undefined) =>
        (text ?? '')
            .toLocaleLowerCase()
            .replace(/[\d\p{P}\p{S}]+/gu, ' ')
            .replace(/\s+/g, ' ')
            .trim();
    const a = plain(bar);
    const b = plain(title);
    if (!a || !b) return false;
    return ` ${a} `.includes(` ${b} `) || ` ${b} `.includes(` ${a} `);
};
