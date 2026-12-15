import { useEffect, useMemo, useState } from "react";
import { useTranslation } from "react-i18next";
import dayjs from "dayjs";
import { getCurrencySymbol } from "@/utils/currency";
import { convertSessionTimeToUserTimezone } from "@/utils/timezone";
import { hasClassRoom, mapUrl, placeText } from "@/lib/live-class/class-place";
import type { SessionDetailsResponse } from "@/routes/study-library/live-class/-types/types";
import { getPublicFileUrl } from "../-hooks/getPublicUrl";
import type { SessionCustomFieldsResponse } from "../-types/type";
import { CourseCatalogueService } from "@/routes/$tagName/-services/course-catalogue-service";
import {
  pickSitePageTemplate,
  resolveTemplate,
  type ResolvedTemplate,
} from "./resolve-template";
import {
  buildSessionTokens,
  mergeLabels,
  TEMPLATE_LABEL_KEYS,
  type PublicPageConfig,
  type TemplateLabelKey,
} from "./session-template-tokens";

interface Args {
  config: PublicPageConfig | null | undefined;
  data: SessionCustomFieldsResponse | undefined;
  sessionDetails: SessionDetailsResponse | null;
  /** Start time converted to the viewer's timezone, as SessionInfo shows it. */
  startIso: string | undefined;
  coverUrl: string | undefined;
  instituteName: string | null;
  instituteLogoUrl: string | null;
  hideInstituteName: boolean;
}

/**
 * The class start as an instant in the viewer's timezone — the same conversion SessionInfo applies, so a template
 * shows exactly the time the standard page shows.
 */
export const convertedStartIso = (
  startTime: string | undefined,
  sessionDetails: SessionDetailsResponse | null,
): string | undefined => {
  if (!startTime) return undefined;
  const tz = (sessionDetails as (SessionDetailsResponse & { timezone?: string }) | null)?.timezone;
  if (tz && sessionDetails?.meetingDate) {
    try {
      return convertSessionTimeToUserTimezone(sessionDetails.meetingDate, startTime, tz).toISOString();
    } catch {
      return startTime;
    }
  }
  return startTime;
};

/** The viewer's own short timezone name, e.g. "IST" or "GMT+4". */
const viewerTimezone = (): string => {
  try {
    return (
      new Intl.DateTimeFormat(undefined, { timeZoneName: "short" })
        .formatToParts(new Date())
        .find((p) => p.type === "timeZoneName")?.value ?? ""
    );
  } catch {
    return "";
  }
};

export function useSessionTemplate({
  config,
  data,
  sessionDetails,
  startIso,
  coverUrl,
  instituteName,
  instituteLogoUrl,
  hideInstituteName,
}: Args) {
  const { t } = useTranslation(["registrationA", "classPlace"]);
  // "Website page": the HTML page of one of the institute's sites, fetched once per visit.
  const siteTag = config?.mode === "site" ? config.siteTag?.trim() : "";
  const sitePageRoute = config?.mode === "site" ? config.pageRoute : "";
  const instituteId = data?.instituteId;
  const [siteTemplate, setSiteTemplate] = useState<ResolvedTemplate | null>(null);
  const [siteLoading, setSiteLoading] = useState<boolean>(!!siteTag);

  useEffect(() => {
    if (!siteTag || !instituteId) {
      setSiteTemplate(null);
      setSiteLoading(false);
      return;
    }
    let cancelled = false;
    setSiteLoading(true);
    CourseCatalogueService.getCourseCatalogueByTagMemo(instituteId, siteTag)
      .then((catalogue) => {
        if (!cancelled) setSiteTemplate(pickSitePageTemplate(catalogue.pages, sitePageRoute));
      })
      .catch(() => {
        if (!cancelled) setSiteTemplate(null); // a site that cannot be read falls back to the standard page
      })
      .finally(() => {
        if (!cancelled) setSiteLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [siteTag, sitePageRoute, instituteId]);

  const template = useMemo(
    () => (config?.mode === "site" ? siteTemplate : resolveTemplate(config)),
    [config, siteTemplate],
  );

  // Only a template that is actually on screen needs the extra media round trips.
  const thumbnailId = template ? sessionDetails?.thumbnailFileId : null;
  const musicId = template ? sessionDetails?.backgroundScoreFileId : null;
  const [thumbnailUrl, setThumbnailUrl] = useState<string | null>(null);
  const [musicUrl, setMusicUrl] = useState<string | null>(null);

  useEffect(() => {
    let cancelled = false;
    setThumbnailUrl(null);
    if (thumbnailId) {
      getPublicFileUrl(thumbnailId)
        .then((u) => !cancelled && setThumbnailUrl(u))
        .catch(() => undefined);
    }
    return () => {
      cancelled = true;
    };
  }, [thumbnailId]);

  useEffect(() => {
    let cancelled = false;
    setMusicUrl(null);
    if (musicId) {
      getPublicFileUrl(musicId)
        .then((u) => !cancelled && setMusicUrl(u))
        .catch(() => undefined);
    }
    return () => {
      cancelled = true;
    };
  }, [musicId]);

  const tokens = useMemo(() => {
    if (!template) return null;
    const defaults: Record<TemplateLabelKey, string> = {
      live_badge: t("liveClass.template.liveBadge", "Live session"),
      register_heading: t("liveClass.template.registerHeading", "Reserve your seat"),
      register_cta: t("liveClass.template.registerCta", "Register"),
      starts_in: t("liveClass.template.startsIn", "Starts in"),
      about: t("liveClass.template.about", "About this session"),
      date: t("liveClass.template.date", "Date"),
      time: t("liveClass.template.time", "Time"),
      entry: t("liveClass.template.entry", "Entry"),
      admit: t("liveClass.template.admit", "Admit one"),
      place: t("liveClass.template.place", "Venue"),
    };
    const labels = mergeLabels(defaults, config?.labels);
    const place = sessionDetails && hasClassRoom(sessionDetails) ? sessionDetails.place : null;
    return buildSessionTokens({
      title: data?.sessionTitle,
      subject: data?.subject,
      startIso,
      descriptionHtml: sessionDetails?.descriptionHtml,
      coverUrl,
      thumbnailUrl,
      hasMusic: !!musicUrl,
      location: placeText(place, (floor) => t("classPlace:floor", { floor })),
      mapUrl: mapUrl(place),
      price:
        data?.paymentRequired && data.price
          ? `${getCurrencySymbol(data.currency || "")}${data.price}`
          : "",
      instituteName: hideInstituteName ? "" : instituteName,
      instituteLogoUrl,
      labels,
      freeLabel: t("liveClass.template.free", "Free"),
      format: {
        date: (iso) => dayjs(iso).format("dddd, D MMM YYYY"),
        dateShort: (iso) => dayjs(iso).format("D MMM"),
        month: (iso) => dayjs(iso).format("MMM").toUpperCase(),
        dayNum: (iso) => dayjs(iso).format("D"),
        weekday: (iso) => dayjs(iso).format("dddd"),
        time: (iso) => dayjs(iso).format("hh:mm A"),
        timezone: viewerTimezone,
      },
    });
  }, [
    template,
    config?.labels,
    data,
    sessionDetails,
    startIso,
    coverUrl,
    thumbnailUrl,
    musicUrl,
    instituteName,
    instituteLogoUrl,
    hideInstituteName,
    t,
  ]);

  return { template, tokens, musicUrl, loading: siteLoading };
}

export { TEMPLATE_LABEL_KEYS };
