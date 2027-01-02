import { useMediaQuery } from "@/hooks/use-media-query";

/** A phone held sideways in a meeting: between the meeting's own rows only a strip is left of the window. */
export const useFlat = (): boolean => useMediaQuery("(max-height: 340px) and (min-width: 500px)");
