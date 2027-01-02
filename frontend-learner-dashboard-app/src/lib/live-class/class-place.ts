/**
 * Where a class is held. Online classes carry none of these fields, so every helper
 * here answers "online" for them and for responses of an older backend.
 */
export interface ClassPlace {
  name?: string | null;
  building?: string | null;
  floor?: string | null;
  latitude?: number | null;
  longitude?: number | null;
}

/** The list API is snake_case, the single-class API camelCase. */
export interface WithClassPlace {
  delivery_mode?: string | null;
  deliveryMode?: string | null;
  place?: ClassPlace | null;
}

const modeOf = (c: WithClassPlace) => c.delivery_mode ?? c.deliveryMode ?? "ONLINE";

/** Held only in a room: there is nothing to join, so no join button or redirect may be offered. */
export const isInPersonOnly = (c: WithClassPlace): boolean => modeOf(c) === "IN_PERSON";

export const hasClassRoom = (c: WithClassPlace): boolean => isInPersonOnly(c) || modeOf(c) === "BOTH";

/** "Room 4, Main Block, Floor 2"; empty when no room is set. */
export function placeText(place: ClassPlace | null | undefined, floorLabel: (floor: string) => string): string {
  const floor = place?.floor?.trim();
  return [place?.name?.trim(), place?.building?.trim(), floor && /^-?\d+$/.test(floor) ? floorLabel(floor) : floor]
    .filter(Boolean)
    .join(", ");
}

export function mapUrl(place: ClassPlace | null | undefined): string | null {
  return place?.latitude == null || place.longitude == null
    ? null
    : `https://www.google.com/maps/search/?api=1&query=${place.latitude},${place.longitude}`;
}
