import { ArrowLeft, CaretRight, Folder, Stack } from "@phosphor-icons/react";
import { Fragment } from "react";
import { useTranslation } from "react-i18next";
import { cn } from "@/lib/utils";
import {
  type LearnerAssessmentFolder,
  type LearnerFolderList,
} from "@/services/assessment-folders";

const FolderImage = ({
  imageUrl,
  icon,
  className,
}: {
  imageUrl?: string | null;
  icon: React.ReactNode;
  className?: string;
}) => (
  <div
    className={cn(
      "flex items-center justify-center overflow-hidden bg-primary-50 text-primary-500",
      className
    )}
  >
    {imageUrl ? (
      <img src={imageUrl} alt="" loading="lazy" className="size-full object-cover" />
    ) : (
      icon
    )}
  </div>
);

/** Live first, so the student sees where to go; the admin's order holds inside each group. */
const liveFirst = <T extends { liveCount: number }>(cards: T[]): T[] =>
  [...cards].sort((a, b) => Number(b.liveCount > 0) - Number(a.liveCount > 0));

const FolderBadge = ({
  tone,
  children,
}: {
  tone: "live" | "upcoming";
  children: React.ReactNode;
}) => (
  <span
    className={cn(
      "inline-flex items-center gap-1.5 rounded-full border px-2.5 py-0.5 text-caption font-medium",
      tone === "live"
        ? "border-success-300 bg-success-50 text-success-700"
        : "border-warning-200 bg-warning-50 text-warning-700"
    )}
  >
    {tone === "live" ? (
      <span
        aria-hidden="true"
        className="size-2 rounded-full bg-success-500 motion-safe:animate-pulse"
      />
    ) : null}
    {children}
  </span>
);

/**
 * The institute's assessment folders as rows: the whole name (it wraps), how many tests,
 * and a Live / Upcoming badge, so a student sees which folder to open without opening
 * them all. Folders with a live test come first. Tapping one opens its tests (with the
 * usual Live / Upcoming / Past tabs). Tests in no folder are listed below by the caller,
 * not behind a row of their own. Inside a folder, the same rows show its subfolders
 * (`subfolders` = true: shorter heading, no subtitle).
 */
export const AssessmentFolderGrid = ({
  data,
  onOpen,
  subfolders = false,
}: {
  data: Pick<LearnerFolderList, "folders">;
  onOpen: (folderId: string) => void;
  subfolders?: boolean;
}) => {
  const { t } = useTranslation("assessment");
  const cards = liveFirst(
    data.folders.map((folder) => ({
      id: folder.id,
      name: folder.name,
      description: folder.description,
      imageUrl: folder.image_url,
      // With subfolders, a folder counts every test under it.
      count: folder.total_count ?? folder.assessment_count,
      subfolderCount: folder.subfolder_count ?? 0,
      // An older server sends no live / upcoming numbers: no badges, original order.
      liveCount: folder.live_count ?? 0,
      upcomingCount: folder.upcoming_count ?? 0,
    }))
  );

  return (
    <div className="flex flex-col gap-4">
      <div>
        <h2 className="text-h3 font-semibold text-foreground">
          {subfolders
            ? t("scheduleTest.folders.subfolders")
            : t("scheduleTest.folders.title")}
        </h2>
        {subfolders ? null : (
          <p className="text-caption text-muted-foreground">
            {t("scheduleTest.folders.subtitle")}
          </p>
        )}
      </div>
      <div className="grid grid-cols-1 gap-3 md:grid-cols-2 lg:grid-cols-3">
        {cards.map((card) => (
          <button
            key={card.id}
            type="button"
            onClick={() => onOpen(card.id)}
            data-dflt-card=""
            data-lift=""
            className={cn(
              "group flex w-full items-start gap-3 rounded-xl border bg-card p-3 text-start transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-300",
              card.liveCount > 0
                ? "border-success-300 bg-success-50 hover:border-success-500"
                : "border-border hover:border-primary-300"
            )}
          >
            <FolderImage
              imageUrl={card.imageUrl}
              icon={<Folder size={24} weight="duotone" />}
              className="size-12 shrink-0 rounded-lg"
            />
            <div className="min-w-0 flex-1">
              <p className="break-words text-body font-semibold text-foreground">
                {card.name}
              </p>
              <p className="text-caption text-muted-foreground">
                {t("scheduleTest.folders.count", { count: card.count })}
                {card.subfolderCount > 0
                  ? ` · ${t("scheduleTest.folders.subfolderCount", {
                      count: card.subfolderCount,
                    })}`
                  : null}
              </p>
              {card.liveCount > 0 || card.upcomingCount > 0 ? (
                <div className="mt-2 flex flex-wrap gap-2">
                  {card.liveCount > 0 ? (
                    <FolderBadge tone="live">
                      {t("scheduleTest.folders.live", { count: card.liveCount })}
                    </FolderBadge>
                  ) : null}
                  {card.upcomingCount > 0 ? (
                    <FolderBadge tone="upcoming">
                      {t("scheduleTest.folders.upcoming", {
                        count: card.upcomingCount,
                      })}
                    </FolderBadge>
                  ) : null}
                </div>
              ) : null}
              {card.description ? (
                <p className="mt-1 line-clamp-2 text-caption text-muted-foreground">
                  {card.description}
                </p>
              ) : null}
            </div>
            <CaretRight
              size={18}
              className="mt-1 shrink-0 text-muted-foreground transition-transform group-hover:translate-x-0.5"
            />
          </button>
        ))}
      </div>
    </div>
  );
};

/**
 * Back one level + the open folder's name, above its tabs. In a subfolder, the folders
 * above it are listed over the name and open on tap.
 */
export const AssessmentFolderHeader = ({
  name,
  imageUrl,
  count,
  isOthers,
  onBack,
  path = [],
  onOpenPath,
}: {
  name: string;
  imageUrl?: string | null;
  count?: number;
  isOthers?: boolean;
  onBack: () => void;
  /** Folders above the open one, top level first. */
  path?: Pick<LearnerAssessmentFolder, "id" | "name">[];
  /** Opens a folder of the path; undefined = the top level. */
  onOpenPath?: (folderId?: string) => void;
}) => {
  const { t } = useTranslation("assessment");
  return (
    <div className="flex items-center gap-3">
      <button
        type="button"
        onClick={onBack}
        aria-label={t("scheduleTest.folders.back")}
        className="flex min-h-11 min-w-11 shrink-0 items-center justify-center rounded-full border border-border bg-card text-foreground hover:bg-muted sm:min-h-9 sm:min-w-9"
      >
        <ArrowLeft size={18} />
      </button>
      <FolderImage
        imageUrl={imageUrl}
        icon={isOthers ? <Stack size={22} /> : <Folder size={22} weight="duotone" />}
        className="size-11 shrink-0 rounded-lg"
      />
      <div className="min-w-0">
        {path.length > 0 && onOpenPath ? (
          <nav
            aria-label={t("scheduleTest.folders.pathLabel")}
            className="flex min-w-0 flex-wrap items-center gap-1 text-caption text-muted-foreground"
          >
            <button
              type="button"
              className="hover:text-primary-500 hover:underline"
              onClick={() => onOpenPath(undefined)}
            >
              {t("scheduleTest.folders.home")}
            </button>
            {path.map((above) => (
              <Fragment key={above.id}>
                <CaretRight size={10} className="shrink-0" />
                <button
                  type="button"
                  className="line-clamp-1 hover:text-primary-500 hover:underline"
                  onClick={() => onOpenPath(above.id)}
                >
                  {above.name}
                </button>
              </Fragment>
            ))}
          </nav>
        ) : null}
        <h2 className="line-clamp-1 text-h3 font-semibold text-foreground">{name}</h2>
        {typeof count === "number" ? (
          <p className="text-caption text-muted-foreground">
            {t("scheduleTest.folders.count", { count })}
          </p>
        ) : null}
      </div>
    </div>
  );
};
