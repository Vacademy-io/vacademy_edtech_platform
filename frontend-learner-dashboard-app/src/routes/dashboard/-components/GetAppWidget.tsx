import { useTranslation } from "react-i18next";
import {
  AppleLogo,
  AppStoreLogo,
  ArrowUpRight,
  DeviceMobile,
  Globe,
  GooglePlayLogo,
  WindowsLogo,
} from "@phosphor-icons/react";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import useSidebarStore from "@/components/common/layout-container/sidebar/useSidebar";
import { cn } from "@/lib/utils";
import { usePlayTheme } from "@/hooks/use-play-theme";
import iconDownloads from "@/assets/cleaner-play/icon-downloads.webp";
import { VIVID_CARD } from "@/components/design-system/play/tones";

/**
 * "Get the app" dashboard widget.
 *
 * The same store links the sidebar footer carries, as a full card on the
 * dashboard rail — for institutes that would rather advertise their app in the
 * page than in a corner of the sidebar. The two surfaces are independent
 * switches (`dashboard.widgets[getApp]` and `sidebar.appLinks`), so an
 * institute can run either, both, or neither.
 *
 * Links come from the institute's domain-routing row via the sidebar store,
 * which is the one place they are normalised (scheme added, self-links
 * dropped). Nothing is fetched here.
 */
export function GetAppWidget() {
  const { t } = useTranslation("dashboard");
  const isPlay = usePlayTheme();
  const playStoreAppLink = useSidebarStore((s) => s.playStoreAppLink);
  const appStoreAppLink = useSidebarStore((s) => s.appStoreAppLink);
  const windowsAppLink = useSidebarStore((s) => s.windowsAppLink);
  const macAppLink = useSidebarStore((s) => s.macAppLink);
  const learnerPortalUrl = useSidebarStore((s) => s.learnerPortalUrl);

  const entries = [
    {
      href: playStoreAppLink,
      label: t("getApp.android"),
      icon: <GooglePlayLogo className="size-5 text-green-600" weight="fill" />,
    },
    {
      href: appStoreAppLink,
      label: t("getApp.ios"),
      icon: <AppStoreLogo className="size-5 text-sky-600" weight="fill" />,
    },
    {
      href: windowsAppLink,
      label: t("getApp.windows"),
      icon: <WindowsLogo className="size-5 text-blue-600" weight="fill" />,
    },
    {
      href: macAppLink,
      label: t("getApp.mac"),
      icon: (
        <AppleLogo
          className="size-5 text-neutral-800 dark:text-neutral-200"
          weight="fill"
        />
      ),
    },
    {
      href: learnerPortalUrl,
      label: t("getApp.webPortal"),
      icon: <Globe className="size-5 text-muted-foreground" weight="duotone" />,
    },
  ].filter((e): e is typeof e & { href: string } => Boolean(e.href));

  // An institute with no app configured gets nothing rather than an empty card
  // telling learners to download something that does not exist.
  if (entries.length === 0) return null;

  return (
    // Play proper: the card is tinted in the institute's own colour.
    <Card
      data-tone="brand"
      className={cn(
        "[.ui-play_&]:rounded-play-card [.ui-play_&]:border [.ui-play_&]:border-play-line [.ui-play_&]:shadow-play-card",
        VIVID_CARD
      )}
    >
      <CardHeader className="pb-3 corp:px-5 dflt:px-5 corp:pb-1 dflt:pb-1 corp:pt-4 dflt:pt-4 [.ui-play_&]:p-4 [.ui-play_&]:pb-3 sm:[.ui-play_&]:p-5 sm:[.ui-play_&]:pb-3">
        <CardTitle className="flex items-center gap-2 text-body font-semibold corp:text-base [.ui-play_&]:gap-3 [.ui-play_&]:font-black [.ui-play_&]:uppercase [.ui-play_&]:tracking-wide [.ui-play_&]:text-play-ink vivid:text-play-tone-ink">
          {isPlay ? (
            // Play: the clay icon on its tinted square, as on every other card.
            <span
              aria-hidden="true"
              className="flex size-11 shrink-0 items-center justify-center rounded-play-card-sm bg-play-info-soft vivid:bg-white vivid:shadow-play-lip-tone-sm"
            >
              <img src={iconDownloads} alt="" className="size-8 object-contain" />
            </span>
          ) : (
            <DeviceMobile className="size-5 text-primary-500 corp:hidden" weight="duotone" />
          )}
          {t("getApp.title")}
        </CardTitle>
      </CardHeader>
      <CardContent className="flex flex-col gap-2 corp:gap-3 dflt:gap-3 corp:px-5 dflt:px-5 corp:pb-5 dflt:pb-5 [.ui-play_&]:gap-3 [.ui-play_&]:px-4 [.ui-play_&]:pb-4 sm:[.ui-play_&]:px-5 sm:[.ui-play_&]:pb-5">
        <p className="text-caption text-muted-foreground [.ui-play_&]:font-semibold [.ui-play_&]:text-play-ink/60 vivid:text-play-tone-ink">
          {t("getApp.subtitle")}
        </p>
        <div className="flex flex-col gap-1 corp:grid corp:grid-cols-2 corp:gap-2 dflt:gap-2 [.ui-play_&]:gap-2">
          {entries.map((entry) => (
            <a
              key={entry.label}
              href={entry.href}
              target="_blank"
              rel="noopener noreferrer"
              className={cn(
                "flex items-center gap-3 rounded-lg px-2 py-2 text-body transition-colors corp:gap-2 dflt:gap-2 corp:border dflt:border corp:border-border dflt:border-border corp:py-1.5 dflt:py-1.5 corp:text-caption dflt:bg-card dflt:text-caption corp:shadow-xs dflt:shadow-xs",
                "hover:bg-muted/60 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring",
                "[.ui-play_&]:rounded-play-card-sm [.ui-play_&]:border [.ui-play_&]:border-play-line [.ui-play_&]:bg-white [.ui-play_&]:px-3 [.ui-play_&]:font-bold [.ui-play_&]:text-play-ink [.ui-play_&]:shadow-play-lip-sm [.ui-play_&]:transition-transform [.ui-play_&]:hover:bg-play-brand-soft [.ui-play_&]:active:translate-y-0.5 [.ui-play_&]:active:shadow-none",
                "vivid:border-play-tone-line vivid:shadow-play-lip-tone-sm vivid:hover:bg-white"
              )}
            >
              <span className="flex size-8 shrink-0 items-center justify-center rounded-md bg-muted/60 corp:size-6 dflt:size-6 corp:bg-transparent dflt:bg-transparent [.ui-play_&]:rounded-full [.ui-play_&]:bg-play-brand-soft">
                {entry.icon}
              </span>
              <span className="min-w-0 flex-1 truncate font-medium [.ui-play_&]:font-bold">
                {entry.label}
              </span>
              <ArrowUpRight
                aria-hidden="true"
                weight="bold"
                className="hidden size-4 shrink-0 text-play-ink/40 [.ui-play_&]:block vivid:text-play-tone-ink rtl:-scale-x-100"
              />
            </a>
          ))}
        </div>
      </CardContent>
    </Card>
  );
}

export default GetAppWidget;
