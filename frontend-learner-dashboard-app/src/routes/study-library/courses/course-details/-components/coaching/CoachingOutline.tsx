import { useEffect, useRef, type ReactNode } from "react";
import { useTranslation } from "react-i18next";
import { useRouter, useRouterState } from "@tanstack/react-router";
import {
  CaretLeft,
  CaretRight,
  CheckCircle,
  CircleHalf,
  ClipboardText,
  Code,
  FileText,
  FilePdf,
  Lock,
  MagnifyingGlass,
  PlayCircle,
  Presentation,
  Question,
  SpeakerHigh,
  Notebook,
  type Icon,
} from "@phosphor-icons/react";
import { Input } from "@/components/ui/input";
import { Skeleton } from "@/components/ui/skeleton";
import { Switch } from "@/components/ui/switch";
import { DownloadNodeButton } from "@/components/common/offline/download-node-button";
import { isItemLocked, localizeUnlockMessage, shouldFilterItem } from "@/components/drip-conditions/helpers";
import { getTerminology, getTerminologyPlural } from "@/components/common/layout-container/sidebar/utils";
import { ContentTerms, SystemTerms } from "@/types/naming-settings";
import type { Slide } from "@/hooks/study-library/use-slides";
import type { ModuleWithChapters } from "@/types/course-structure";
import { levelCode, monogram } from "@/components/design-system/coaching/coaching-code";
import {
  CoachCode,
  CoachMeter,
  CoachMonogram,
  COACH_ROW,
  COACH_ROW_BUTTON,
} from "@/components/design-system/coaching/parts";
import { cn, toTitleCase } from "@/lib/utils";
import { chapterDoneCount, slideKind, slideRowState, type SlideKind } from "../fun/course-outline";
import {
  isMaterial,
  listedSlides,
  moduleGroups,
  resolveView,
  slideLock,
  type ChapterEntry,
  type ModuleGroup,
  type OutlineData,
} from "./outline-model";

type SlidesStatus = "idle" | "loading" | "loaded" | "error";

interface CoachingOutlineProps {
  data: OutlineData;
  isLoading: boolean;
  slidesByChapter: Record<string, Slide[] | undefined>;
  statusByChapter: Record<string, SlidesStatus | undefined>;
  loadSlides: (chapterId: string) => void;
  subjectPercent: (subjectId: string) => number;
  modulePercent: (mod: ModuleWithChapters) => number;
  chapterPercent: (chapterId: string) => number;
  /** The institute hides progress on the course page. */
  hideProgress: boolean;
  /** The institute prints codes ("CH - 01") before names. */
  showCodes: boolean;
  search: string;
  onSearch: (value: string) => void;
  onlyUnfinished: boolean;
  onOnlyUnfinished: (value: boolean) => void;
  /** The outline's own filter: the search text and "only unfinished". */
  filterSlides: (slides: Slide[]) => Slide[];
  threshold: number;
  /** The lesson last opened on this device, when it is in this course. */
  resumeSlideId: string | null;
  canOpenSlides: boolean;
  onOpenSlide: (entry: ChapterEntry, slide: Slide) => void;
  slideMeta: (slide: Slide) => string;
  packageSessionId: string;
}

/** Marks a step this list took, so its Back can undo it instead of adding another. */
const DRILL = "coachDrill";

const KIND_ICON: Partial<Record<SlideKind, Icon>> = {
  video: PlayCircle,
  htmlVideo: PlayCircle,
  audio: SpeakerHigh,
  pdf: FilePdf,
  presentation: Presentation,
  doc: FileText,
  code: Code,
  quiz: Question,
  question: Question,
  assessment: ClipboardText,
  assignment: Notebook,
};
const KIND_TONE: Partial<Record<SlideKind, string>> = {
  video: "blue",
  htmlVideo: "blue",
  audio: "teal",
  pdf: "coral",
  presentation: "amber",
  doc: "slate",
  code: "teal",
  quiz: "violet",
  question: "violet",
  assessment: "violet",
  assignment: "green",
};

const TAB =
  "-mb-px min-h-11 shrink-0 border-b-2 px-1 text-body transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring";

export function CoachingOutline(props: CoachingOutlineProps) {
  const { data, isLoading, slidesByChapter, statusByChapter, loadSlides, search, onlyUnfinished } = props;
  const { t } = useTranslation("coaching");
  const router = useRouter();
  const at = useRouterState({ select: (s) => (s.location.search as { at?: string }).at });
  const material = useRouterState({ select: (s) => (s.location.search as { view?: string }).view }) === "material";
  const drilled = useRouterState({
    select: (s) => (s.location.state as unknown as Record<string, unknown>)[DRILL] === true,
  });
  const topRef = useRef<HTMLDivElement>(null);

  const chapterTerm = getTerminology(ContentTerms.Chapters, SystemTerms.Chapters);
  const chaptersTerm = getTerminologyPlural(ContentTerms.Chapters, SystemTerms.Chapters);
  const slidesTerm = getTerminologyPlural(ContentTerms.Slides, SystemTerms.Slides);

  const go = (next: { at?: string; view?: "material" }, how: "open" | "swap" = "open") => {
    const swap = how === "swap";
    router.navigate({
      to: router.state.location.pathname,
      search: ((prev: Record<string, unknown>) => ({ ...prev, at: next.at, view: next.view })) as never,
      // A step in is one the phone's own Back undoes; a tab is not a step.
      replace: swap,
      resetScroll: false,
      state: ((prev: Record<string, unknown>) => ({ ...prev, [DRILL]: swap ? prev[DRILL] : true })) as never,
    });
  };

  const view = resolveView(data, at);
  // An address that opens nothing here (locked since, or another batch's) goes back to the list.
  const loaded = !isLoading && data.subjects.some((subject) => data.modulesBySubject[subject.id] !== undefined);
  const lost = loaded && view === null;
  useEffect(() => {
    if (lost) go({}, "swap");
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [lost]);

  // Opening a level starts at its top, as a page would.
  const shownAt = useRef(at);
  useEffect(() => {
    if (shownAt.current === at) return;
    shownAt.current = at;
    if (at) window.scrollTo({ top: 0 });
    else topRef.current?.scrollIntoView({ block: "center" });
  }, [at]);

  // The chapter that is open, and every chapter under Study material or a search, needs its slides.
  const openChapterId = view?.level === "chapter" ? view.entry.chapter.id : null;
  const subjectId = view?.level === "subject" ? view.subject.id : null;
  const searching = search.trim() !== "" && view?.level !== "chapter";
  const groups =
    data.flat || (data.depth === 5 && !subjectId && !searching)
      ? []
      : moduleGroups(data, subjectId).filter((group) => {
          // A search from the course's first page covers every subject that is open.
          const subjectEval = data.depth === 5 ? data.subjectEvaluations[group.subject.id] : undefined;
          return !shouldFilterItem(subjectEval) && !isItemLocked(subjectEval);
        });
  const wanted = openChapterId
    ? [openChapterId]
    : material || searching || onlyUnfinished || data.flat
      ? (data.flat ? moduleGroups(data, null) : groups).flatMap((group) =>
          group.chapters.filter((entry) => !entry.locked).map((entry) => entry.chapter.id),
        )
      : [];
  const missing = wanted.filter((id) => (statusByChapter[id] ?? "idle") === "idle").join(" ");
  useEffect(() => {
    if (missing) missing.split(" ").forEach((id) => loadSlides(id));
  }, [missing, loadSlides]);

  if (isLoading || !view) {
    return (
      <div aria-busy="true" className="flex flex-col gap-3">
        {Array.from({ length: 4 }, (_, i) => (
          <div key={i} className="flex min-h-16 items-center gap-3 rounded-xl border border-border p-3 sm:px-4">
            <Skeleton className="size-12 rounded-lg" />
            <Skeleton className="h-4 w-1/2" />
          </div>
        ))}
      </div>
    );
  }

  const back = () => {
    if (drilled) {
      router.history.back();
      return;
    }
    const parent = view.level === "chapter" && data.depth === 5 ? view.entry.subject.id : undefined;
    go({ at: parent, view: parent && material ? "material" : undefined }, "swap");
  };

  const tools = (
    <div className="flex flex-wrap items-center gap-x-4 gap-y-3">
      <div className="relative min-w-0 flex-1 basis-44">
        <MagnifyingGlass
          size={16}
          aria-hidden
          className="pointer-events-none absolute start-3 top-1/2 -translate-y-1/2 text-muted-foreground"
        />
        <Input
          type="search"
          value={search}
          onChange={(e) => props.onSearch(e.target.value)}
          placeholder={t("course.search", { slides: slidesTerm })}
          aria-label={t("course.search", { slides: slidesTerm })}
          className="h-10 rounded-lg ps-9"
        />
      </div>
      <label className="flex min-h-10 cursor-pointer items-center gap-2 text-caption text-muted-foreground">
        <Switch checked={onlyUnfinished} onCheckedChange={props.onOnlyUnfinished} />
        {t("course.onlyUnfinished")}
      </label>
      {view.level === "root" && (
        <DownloadNodeButton
          nodeId={props.packageSessionId}
          nodeType="COURSE"
          packageSessionId={props.packageSessionId}
          compact
        />
      )}
    </div>
  );

  const empty = (text: string) => (
    <p className="rounded-xl border border-dashed border-border px-4 py-8 text-center text-sm text-muted-foreground">
      {text}
    </p>
  );
  const nothingMatches = () =>
    empty(search.trim() || onlyUnfinished ? t("course.noMatch") : t("course.noSlides", { slides: slidesTerm }));

  const head = (title: string, eyebrow: string, percent: number) => (
    <div className="flex items-center gap-2">
      <button
        type="button"
        onClick={back}
        aria-label={t("course.back")}
        className="-ms-2 flex size-10 shrink-0 items-center justify-center rounded-lg text-foreground transition-colors hover:bg-muted focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
      >
        <CaretLeft size={22} aria-hidden className="rtl:-scale-x-100" />
      </button>
      <div className="min-w-0 flex-1">
        {eyebrow && <p className="truncate text-caption text-muted-foreground">{eyebrow}</p>}
        <h2 className="line-clamp-2 break-words text-title font-semibold leading-snug text-foreground sm:text-h3">
          {title}
        </h2>
      </div>
      {!props.hideProgress && <CoachMeter percent={percent} />}
    </div>
  );

  const slideRow = (entry: ChapterEntry, slide: Slide) => (
    <SlideRow
      key={slide.id}
      slide={slide}
      {...slideLock(data, entry, slide)}
      meta={props.slideMeta(slide)}
      state={slideRowState(slide.percentage_completed, props.threshold)}
      hideProgress={props.hideProgress}
      resume={slide.id === props.resumeSlideId}
      canOpen={props.canOpenSlides}
      onOpen={() => props.onOpenSlide(entry, slide)}
      packageSessionId={props.packageSessionId}
    />
  );

  /** The lessons of one chapter, or what stands in for them. */
  const slideList = (entry: ChapterEntry) => {
    const id = entry.chapter.id;
    const status = statusByChapter[id] ?? "idle";
    if (slidesByChapter[id] === undefined && status !== "loaded") {
      if (status === "error") {
        return (
          <div className="flex flex-col items-center gap-3 rounded-xl border border-dashed border-border px-4 py-8 text-center">
            <p className="text-sm text-muted-foreground">{t("course.loadFailed")}</p>
            <button
              type="button"
              onClick={() => loadSlides(id)}
              className="h-10 rounded-lg border border-coach-ink px-4 text-sm font-semibold text-coach-ink hover:bg-coach-soft focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
            >
              {t("course.retry")}
            </button>
          </div>
        );
      }
      return <RowsSkeleton />;
    }
    const all = listedSlides(data, slidesByChapter[id]);
    const rows = props.filterSlides(material ? all.filter(isMaterial) : all);
    if (rows.length === 0) return nothingMatches();
    return <ul className="flex flex-col gap-3">{rows.map((slide) => slideRow(entry, slide))}</ul>;
  };

  const results = () => {
    const found = groups.flatMap((group) =>
      group.chapters
        .filter((entry) => !entry.locked)
        .map((entry) => {
          const all = listedSlides(data, slidesByChapter[entry.chapter.id]);
          return { entry, slides: props.filterSlides(material ? all.filter(isMaterial) : all) };
        }),
    );
    const hits = found.filter((item) => item.slides.length > 0);
    if (hits.length === 0) {
      const waiting = found.some(({ entry }) => {
        const status = statusByChapter[entry.chapter.id] ?? "idle";
        return status === "idle" || status === "loading";
      });
      return waiting ? <RowsSkeleton /> : nothingMatches();
    }
    return (
      <div className="flex flex-col gap-5">
        {hits.map(({ entry, slides }) => (
          <section key={entry.chapter.id} className="flex flex-col gap-3">
            <h3 className="text-body font-semibold text-foreground">{entry.chapter.chapter_name}</h3>
            <ul className="flex flex-col gap-3">{slides.map((slide) => slideRow(entry, slide))}</ul>
          </section>
        ))}
      </div>
    );
  };

  const chapterCard = (entry: ChapterEntry, slides: Slide[], number: number, code: string) => {
    const { chapter, locked } = entry;
    const known = slidesByChapter[chapter.id] !== undefined;
    const done = chapterDoneCount(slides, props.threshold)?.done ?? 0;
    const percent = props.chapterPercent(chapter.id);
    const count = !known
      ? ""
      : material
        ? t("course.notes", { count: slides.length })
        : t("course.countOf", { count: slides.length, slides: slidesTerm });
    const doneText =
      known && !material && !props.hideProgress && done > 0 && slides.length > 0
        ? t("course.done", { count: done })
        : "";
    const resume = !locked && slides.some((slide) => slide.id === props.resumeSlideId);
    return (
      <li key={chapter.id} className={cn(COACH_ROW, "py-3.5", locked && "bg-muted/60 hover:border-border")}>
        <button
          type="button"
          disabled={locked}
          onClick={() => go({ at: chapter.id, view: material ? "material" : undefined })}
          aria-label={chapter.chapter_name}
          className={COACH_ROW_BUTTON}
        />
        <span className="flex min-w-0 flex-1 flex-col gap-1">
          {(props.showCodes || resume) && (
            <span className="flex flex-wrap items-center gap-2">
              {props.showCodes && <CoachCode>{levelCode(code, number)}</CoachCode>}
              {resume && <ContinueChip />}
            </span>
          )}
          <span className="line-clamp-3 break-words text-base font-medium leading-snug text-foreground">
            {chapter.chapter_name}
          </span>
          {locked ? (
            <LockLine message={entry.unlockMessage} />
          ) : (
            (count || doneText) && (
              <span className="text-caption text-muted-foreground">{[count, doneText].filter(Boolean).join(" · ")}</span>
            )
          )}
        </span>
        <span className="relative">
          {!(locked && data.depth === 5) && (
            <DownloadNodeButton
              nodeId={chapter.id}
              nodeType="CHAPTER"
              packageSessionId={props.packageSessionId}
              compact
            />
          )}
        </span>
        {locked ? (
          <Lock size={18} aria-hidden className="shrink-0 text-muted-foreground" />
        ) : (
          <>
            {!props.hideProgress && !material && percent >= 100 && (
              <CheckCircle size={20} weight="fill" className="shrink-0 text-success-600" aria-label={t("course.finished")} />
            )}
            <CaretRight size={18} aria-hidden className="shrink-0 text-muted-foreground rtl:-scale-x-100" />
          </>
        )}
      </li>
    );
  };

  /** "Chapters" and "Study material", once something here is known to be reading material. */
  const materialTabs = () => {
    const hasMaterial =
      material ||
      groups.some((group) =>
        group.chapters.some(
          (entry) => !entry.locked && listedSlides(data, slidesByChapter[entry.chapter.id]).some(isMaterial),
        ),
      );
    if (!hasMaterial) return null;
    const tab = (label: string, open: boolean, onOpen: () => void) => (
      <button
        type="button"
        role="tab"
        aria-selected={open}
        onClick={onOpen}
        className={cn(
          TAB,
          open
            ? "border-coach-ink font-semibold text-coach-ink"
            : "border-transparent text-muted-foreground hover:text-foreground",
        )}
      >
        {label}
      </button>
    );

    return (
      <div role="tablist" className="-mt-2 flex gap-6 overflow-x-auto border-b border-border">
        {tab(chaptersTerm, !material, () => go({ at }, "swap"))}
        {tab(t("course.studyMaterial"), material, () => go({ at, view: "material" }, "swap"))}
      </div>
    );
  };

  /** The chapters under their modules. */
  const chapterList = () => {
    const slidesOf = (entry: ChapterEntry) => {
      const all = listedSlides(data, slidesByChapter[entry.chapter.id]);
      return material ? all.filter(isMaterial) : all;
    };
    const materialCode = t("course.materialCode");
    let materialNumber = 0;
    const sections = groups
      .map((group: ModuleGroup) => ({
        group,
        cards: group.chapters
          .filter((entry) => {
            const known = slidesByChapter[entry.chapter.id] !== undefined;
            if (material) return !entry.locked && slidesOf(entry).length > 0;
            // "Only unfinished" leaves out a chapter with nothing left in it.
            return !onlyUnfinished || !known || props.filterSlides(slidesOf(entry)).length > 0;
          })
          .map((entry) =>
            material
              ? chapterCard(entry, slidesOf(entry), (materialNumber += 1), materialCode)
              : chapterCard(entry, slidesOf(entry), entry.number, chapterTerm),
          ),
      }))
      .filter(({ cards, group }) => cards.length > 0 || (!material && !onlyUnfinished && group.named));

    return (
      <>
        {sections.length === 0
          ? wanted.some((id) => ["idle", "loading"].includes(statusByChapter[id] ?? "idle"))
            ? <RowsSkeleton />
            : nothingMatches()
          : sections.map(({ group, cards }) => (
              <section key={group.mod.module.id} className="flex flex-col gap-3">
                {group.named && (
                  <header className="flex min-h-8 items-center gap-3">
                    <h3 className="min-w-0 flex-1 break-words text-body font-semibold text-foreground">
                      {group.mod.module.module_name}
                      {group.locked && <LockLine message={group.unlockMessage} />}
                    </h3>
                    {group.locked ? (
                      <Lock size={18} aria-hidden className="shrink-0 text-muted-foreground" />
                    ) : (
                      <>
                        {!props.hideProgress && (
                          <span className="shrink-0 text-caption tabular-nums text-muted-foreground">
                            {props.modulePercent(group.mod)}%
                          </span>
                        )}
                        <DownloadNodeButton
                          nodeId={group.mod.module.id}
                          nodeType="MODULE"
                          packageSessionId={props.packageSessionId}
                          compact
                        />
                      </>
                    )}
                  </header>
                )}
                {!group.locked && <ul className="flex flex-col gap-3">{cards}</ul>}
              </section>
            ))}
      </>
    );
  };

  const subjectList = () => {
    const rows = data.subjects.filter((subject) => {
      if (shouldFilterItem(data.subjectEvaluations[subject.id])) return false;
      return !onlyUnfinished || props.subjectPercent(subject.id) < 100;
    });
    if (rows.length === 0) return nothingMatches();
    return (
      <ul className="flex flex-col gap-3">
        {rows.map((subject) => {
          const evaluation = data.subjectEvaluations[subject.id];
          const locked = isItemLocked(evaluation);
          const name = toTitleCase(subject.subject_name);
          return (
            <li key={subject.id} className={cn(COACH_ROW, locked && "bg-muted/60 hover:border-border")}>
              <button
                type="button"
                disabled={locked}
                onClick={() => go({ at: subject.id })}
                aria-label={name}
                className={COACH_ROW_BUTTON}
              />
              <CoachMonogram>{monogram(name)}</CoachMonogram>
              <span className="flex min-w-0 flex-1 flex-col gap-0.5">
                <span className="line-clamp-2 break-words text-base font-medium leading-snug text-foreground">{name}</span>
                {locked && <LockLine message={evaluation?.unlockMessage} />}
              </span>
              {locked ? (
                <Lock size={18} aria-hidden className="shrink-0 text-muted-foreground" />
              ) : (
                <>
                  <span className="relative">
                    <DownloadNodeButton
                      nodeId={subject.id}
                      nodeType="SUBJECT"
                      packageSessionId={props.packageSessionId}
                      compact
                    />
                  </span>
                  {!props.hideProgress && <CoachMeter percent={props.subjectPercent(subject.id)} />}
                  <CaretRight size={18} aria-hidden className="shrink-0 text-muted-foreground rtl:-scale-x-100" />
                </>
              )}
            </li>
          );
        })}
      </ul>
    );
  };

  const flatList = () => {
    const entries = moduleGroups(data, null).flatMap((group) => group.chapters);
    if (entries.length === 0) return nothingMatches();
    return entries.map((entry) => <div key={entry.chapter.id}>{slideList(entry)}</div>);
  };

  let body: ReactNode;
  if (view.level === "chapter") {
    const { entry } = view;
    const parents = [
      data.depth === 5 ? toTitleCase(entry.subject.subject_name) : "",
      material ? t("course.studyMaterial") : "",
    ];
    body = (
      <>
        {head(entry.chapter.chapter_name, parents.filter(Boolean).join(" · "), props.chapterPercent(entry.chapter.id))}
        {tools}
        {slideList(entry)}
      </>
    );
  } else if (view.level === "subject") {
    body = (
      <>
        {head(toTitleCase(view.subject.subject_name), "", props.subjectPercent(view.subject.id))}
        {materialTabs()}
        {tools}
        {searching ? results() : chapterList()}
      </>
    );
  } else {
    body = (
      <>
        {!data.flat && data.depth !== 5 && materialTabs()}
        {tools}
        {data.flat ? flatList() : searching ? results() : data.depth === 5 ? subjectList() : chapterList()}
      </>
    );
  }

  return (
    <div ref={topRef} className="flex flex-col gap-4">
      {body}
    </div>
  );
}

function RowsSkeleton() {
  return (
    <div aria-busy="true" className="flex flex-col gap-3">
      {Array.from({ length: 3 }, (_, i) => (
        <div key={i} className="flex min-h-16 flex-col justify-center gap-2 rounded-xl border border-border p-3 sm:px-4">
          <Skeleton className="h-3 w-16" />
          <Skeleton className="h-4 w-2/3" />
        </div>
      ))}
    </div>
  );
}

function ContinueChip() {
  const { t } = useTranslation("coaching");
  return (
    <span className="rounded bg-coach-ink px-1.5 py-0.5 text-xs font-semibold text-white">{t("course.continue")}</span>
  );
}

function LockLine({ message }: { message?: string | null }) {
  const { t } = useTranslation("coaching");
  const { t: tDrip } = useTranslation("courseComponentsExtra");
  return (
    <span className="block break-words text-caption font-normal text-muted-foreground">
      {localizeUnlockMessage(message, tDrip) || t("course.locked")}
    </span>
  );
}

function SlideRow({
  slide,
  locked,
  unlockMessage,
  meta,
  state,
  hideProgress,
  resume,
  canOpen,
  onOpen,
  packageSessionId,
}: {
  slide: Slide;
  locked: boolean;
  unlockMessage?: string | null;
  meta: string;
  state: ReturnType<typeof slideRowState>;
  hideProgress: boolean;
  resume: boolean;
  canOpen: boolean;
  onOpen: () => void;
  packageSessionId: string;
}) {
  const { t } = useTranslation("coaching");
  const kind = slideKind(slide);
  const KindIcon = KIND_ICON[kind] ?? FileText;
  const openable = canOpen && !locked;
  return (
    <li
      data-coach-tone={KIND_TONE[kind] ?? "slate"}
      className={cn(COACH_ROW, !openable && "hover:border-border", locked && "bg-muted/60")}
    >
      <button
        type="button"
        disabled={!openable}
        onClick={onOpen}
        aria-label={slide.title}
        className={COACH_ROW_BUTTON}
      />
      <span className="flex size-10 shrink-0 items-center justify-center rounded-lg bg-coach-tone-soft text-coach-tone">
        <KindIcon size={22} weight="duotone" aria-hidden />
      </span>
      <span className="flex min-w-0 flex-1 flex-col gap-0.5">
        {resume && !locked && (
          <span className="flex">
            <ContinueChip />
          </span>
        )}
        <span className="line-clamp-3 break-words text-body font-medium leading-snug text-foreground">{slide.title}</span>
        {locked ? (
          <LockLine message={unlockMessage} />
        ) : (
          meta && <span className="truncate text-caption text-muted-foreground">{meta}</span>
        )}
      </span>
      {!locked && (
        <span className="relative">
          <DownloadNodeButton nodeId={slide.id} nodeType="SLIDE" packageSessionId={packageSessionId} compact />
        </span>
      )}
      {locked ? (
        <Lock size={18} aria-hidden className="shrink-0 text-muted-foreground" />
      ) : (
        <>
          {!hideProgress && state === "done" && (
            <CheckCircle size={20} weight="fill" className="shrink-0 text-success-600" aria-label={t("course.finished")} />
          )}
          {!hideProgress && state === "inProgress" && (
            <CircleHalf size={20} weight="fill" className="shrink-0 text-coach-ink rtl:-scale-x-100" aria-label={t("course.started")} />
          )}
          {openable && (
            <CaretRight size={18} aria-hidden className="shrink-0 text-muted-foreground rtl:-scale-x-100" />
          )}
        </>
      )}
    </li>
  );
}
