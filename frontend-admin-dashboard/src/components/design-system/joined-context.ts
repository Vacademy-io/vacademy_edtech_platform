import { createContext, useContext } from 'react';

/**
 * True inside a card whose content runs to its edges (`<SectionCard flush>`). A table or a strip
 * of numbers there draws no frame of its own: never a box inside a box.
 */
export const JoinedContext = createContext(false);

export const useJoined = (): boolean => useContext(JoinedContext);
