/** What an icon-only button does, in one word. The texts are in `common.json`, under `buttons`. */
export type ActionName =
    | 'close'
    | 'remove'
    | 'clear'
    | 'delete'
    | 'edit'
    | 'more'
    | 'add'
    | 'increase'
    | 'decrease'
    | 'back'
    | 'previous'
    | 'next'
    | 'first'
    | 'last'
    | 'toggle'
    | 'moveUp'
    | 'moveDown'
    | 'copy'
    | 'duplicate'
    | 'view'
    | 'hide'
    | 'showHide'
    | 'download'
    | 'upload'
    | 'refresh'
    | 'reset'
    | 'undo'
    | 'redo'
    | 'search'
    | 'settings'
    | 'options'
    | 'filter'
    | 'save'
    | 'info'
    | 'send'
    | 'open'
    | 'link'
    | 'print'
    | 'drag'
    | 'zoomIn'
    | 'zoomOut'
    | 'fullScreen'
    | 'playPause'
    | 'pickDate'
    | 'menu'
    | 'selectAll'
    | 'selectRow';

type Read = (key: string) => string;
let read: Read | null = null;

/**
 * `i18n.ts` hands over the texts. This file does not import i18next itself: the class page on
 * phones uses the same input field, and leaves the library out to stay small.
 */
export const readActionNamesWith = (translate: Read) => {
    read = translate;
};

/** 'moveUp' -> 'Move up', where the app has no text files. */
const plain = (name: ActionName) =>
    (name.charAt(0).toUpperCase() + name.slice(1)).replace(
        /(?!^)[A-Z]/g,
        (c) => ` ${c.toLowerCase()}`
    );

/**
 * The name of a button that shows only an icon: `<button title={actionName('delete')}>`.
 * People see it when they rest the pointer on the icon, and a screen reader says it.
 */
export const actionName = (name: ActionName): string =>
    read ? read(`common:buttons.${name}`) : plain(name);
