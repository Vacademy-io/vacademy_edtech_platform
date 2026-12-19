import { lazy } from "react";

/**
 * The chat widget's code (markdown, maths rendering, voice, ~1 MB) is not needed to
 * paint any page, so it is split out and fetched after the page is up. These are the
 * only places that should name the heavy components; the chat's state (ChatbotProvider,
 * useChatbotContext) stays in the main bundle, so nothing is lost while a chunk loads.
 */
export const LazyChatbotPanel = lazy(() =>
    import("./ChatbotPanel").then((m) => ({ default: m.ChatbotPanel }))
);

export const LazyChatbotFloatingButton = lazy(() =>
    import("./ChatbotFloatingButton").then((m) => ({ default: m.ChatbotFloatingButton }))
);

export const LazyChatbotSidePanel = lazy(() =>
    import("./ChatbotSidePanel").then((m) => ({ default: m.ChatbotSidePanel }))
);
