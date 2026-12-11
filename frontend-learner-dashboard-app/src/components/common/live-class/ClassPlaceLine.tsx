import { useTranslation } from "react-i18next";
import { Door, VideoCamera } from "@phosphor-icons/react";
import { cn } from "@/lib/utils";
import { hasClassRoom, isInPersonOnly, mapUrl, placeText, type WithClassPlace } from "@/lib/live-class/class-place";

/**
 * "In person · Room 4, Main Block" with a map link when the room has a location.
 * Renders nothing for an online class. Colour and size come from the surroundings.
 */
export function ClassPlaceLine({
  session,
  iconSize = 16,
  className,
}: {
  session: WithClassPlace;
  iconSize?: number;
  className?: string;
}) {
  const { t } = useTranslation("classPlace");
  if (!hasClassRoom(session)) return null;

  const mode = isInPersonOnly(session) ? t("inPerson") : t("inPersonOrOnline");
  const place = placeText(session.place, (floor) => t("floor", { floor }));
  const map = mapUrl(session.place);

  return (
    <span className={cn("inline-flex min-w-0 items-start gap-1", className)}>
      <Door size={iconSize} className="mt-0.5 shrink-0" aria-hidden />
      <span className="min-w-0 break-words">
        {mode}
        {place && (
          <>
            {" · "}
            <bdi>{place}</bdi>
          </>
        )}
        {map && (
          <>
            {" "}
            <a
              href={map}
              target="_blank"
              rel="noopener noreferrer"
              className="font-medium underline underline-offset-2"
            >
              {t("map")}
            </a>
          </>
        )}
      </span>
    </span>
  );
}

/** What an in-person class says while it runs, where an online one says LIVE. */
export function ClassNow() {
  return <>{useTranslation("classPlace").t("now")}</>;
}

/** A door for a class held only in a room, the camera for any class people can join online. */
export function ClassIcon({ session, size }: { session: WithClassPlace; size: number }) {
  return isInPersonOnly(session) ? <Door size={size} /> : <VideoCamera size={size} />;
}
