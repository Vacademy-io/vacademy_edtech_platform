import { createContext, useContext } from 'react';

/**
 * True inside the public /training page. Admin-only extras (the short-link share button, which
 * needs an admin session) hide themselves there.
 */
export const TrainingPublicContext = createContext(false);

export const useTrainingIsPublic = () => useContext(TrainingPublicContext);
