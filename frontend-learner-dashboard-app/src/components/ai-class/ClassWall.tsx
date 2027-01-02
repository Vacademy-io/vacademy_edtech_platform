import { memo, useCallback, useEffect, useRef, useState, useSyncExternalStore } from "react";
import { Chalkboard, Check, CircleNotch, HandPalm, UsersThree, VideoCameraSlash, X } from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";

import { MyButton } from "@/components/design-system/button";
import { EmptyState } from "@/components/design-system/states";
import { ToggleGroup, ToggleGroupItem } from "@/components/ui/toggle-group";
import type { AiClassController, ClassWall as Wall } from "@/lib/ai-class/controller";
import type { RosterPerson } from "@/lib/ai-class/protocol";
import { cn } from "@/lib/utils";

import { useActiveness } from "./activeness";
import { LetSpeak, Line } from "./AssistantPanel";
import { useNumbers } from "./use-numbers";

const SHOWN = ["all", "away", "quiet", "hand"] as const;
type Shown = (typeof SHOWN)[number];
const belongs = (person: RosterPerson, shown: Shown): boolean =>
  shown === "all" || (shown === "hand" ? person.hand : person.act === shown);

const PROBLEMS = new Set(["left", "camera_off", "no_answer"]);

interface TileProps extends Pick<Wall, "photo" | "onPhoto" | "lookAt"> {
  person: RosterPerson;
  /** Quiet or away, and why; empty for somebody who is active. */
  label: string;
  why: string;
  watching: boolean;
}

/** One learner: their newest photo, and what needs the teacher's eye. A tap opens their camera. */
const Tile = memo<TileProps>(({ person, label, why, watching, photo, onPhoto, lookAt }) => {
  const { t } = useTranslation("aiClass");
  const { identity, name, act, hand, now, camera } = person;
  const newest = () => photo(identity);
  const shot = useSyncExternalStore(useCallback((changed) => onPhoto(identity, changed), [onPhoto, identity]), newest, newest);
  const off = camera === false;
  return (
    <li className="min-w-0" data-seat={identity}>
      <button
        type="button"
        disabled={off}
        aria-pressed={watching}
        onClick={() => lookAt(watching ? null : identity)}
        className={cn(
          "flex w-full flex-col overflow-hidden rounded-xl border-2 bg-card text-start shadow-sm transition duration-fast ease-out-soft",
          "focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-500 focus-visible:ring-offset-2",
          watching ? "border-primary-500" : "border-border",
          !off && "hover:border-primary-500",
        )}
      >
        <span className="relative grid aspect-square w-full place-items-center bg-muted">
          {shot && !off ? (
            <img src={shot.url} alt="" className="absolute inset-0 size-full object-cover" />
          ) : (
            <span aria-hidden="true" className="grid size-12 place-items-center rounded-full bg-card text-title font-semibold text-foreground">
              {name.trim().charAt(0).toUpperCase()}
            </span>
          )}
          {label && (
            <span
              className={cn(
                "absolute start-1.5 top-1.5 rounded-full border px-2 py-0.5 text-caption font-semibold text-foreground",
                act === "away" ? "border-danger-300 bg-danger-50" : "border-warning-300 bg-warning-50",
              )}
            >
              {label}
            </span>
          )}
          <span className="absolute bottom-1.5 end-1.5 flex gap-1">
            {hand && (
              <span className="grid size-7 place-items-center rounded-full bg-card shadow-sm">
                <HandPalm size={18} weight="fill" role="img" aria-label={t("assist.roster.hand")} className="text-warning-600" />
              </span>
            )}
            {now === true && (
              <span className="grid size-7 place-items-center rounded-full bg-card shadow-sm">
                <Check size={18} weight="bold" role="img" aria-label={t("assist.roster.answeredNow")} className="text-success-600" />
              </span>
            )}
          </span>
        </span>
        <span className="flex w-full flex-col px-2 py-1.5">
          <span className="truncate text-body font-semibold text-foreground">{name}</span>
          <span className="flex min-h-5 items-center gap-1 text-caption text-muted-foreground">
            {off && <VideoCameraSlash size={14} className="shrink-0" aria-hidden="true" />}
            <span className="min-w-0 break-words">{why || (off ? t("assist.roster.noCamera") : act === "active" ? t("active.active") : "")}</span>
          </span>
        </span>
      </button>
    </li>
  );
});
Tile.displayName = "Tile";

/** The learner whose camera is open now, large: beside the photos, or on a phone in their place. */
const LiveLook: React.FC<{ controller: AiClassController; look: NonNullable<Wall["look"]>; acts: ReturnType<ReturnType<typeof useActiveness>> }> = ({
  controller, look, acts,
}) => {
  const { t } = useTranslation("aiClass");
  const { mount, lookAt } = controller.assist.wall;
  const box = useRef<HTMLDivElement>(null);
  useEffect(() => {
    mount(box.current);
    return () => mount(null);
  }, [mount]);
  const { identity, name, on } = look;
  return (
    <section
      aria-label={t("wall.look.label", { name })}
      className="flex w-full shrink-0 flex-col gap-3 overflow-y-auto rounded-2xl border border-border bg-card p-3 shadow-sm sm:w-2/5"
    >
      <div className="relative min-h-40 w-full flex-1 overflow-hidden rounded-xl bg-muted">
        <div ref={box} className="size-full" />
        {!on && (
          <p role="status" className="absolute inset-0 flex items-center justify-center gap-2 p-3 text-center text-body text-foreground">
            <CircleNotch size={20} className="shrink-0 animate-spin text-primary-500" aria-hidden="true" />
            {t("wall.look.opening", { name })}
          </p>
        )}
      </div>
      <div className="flex min-w-0 shrink-0 flex-col gap-2">
        <h3 className="break-words text-subtitle font-semibold text-foreground">{name}</h3>
        {acts && <p className="text-body text-foreground">{[acts.label, acts.why].filter(Boolean).join(" · ")}</p>}
        <p className="min-h-5 text-caption text-muted-foreground">{on && t("wall.look.told", { name })}</p>
        <div className="flex flex-wrap gap-2">
          <LetSpeak controller={controller} identity={identity} name={name} />
          <MyButton type="button" buttonType="secondary" onClick={() => lookAt(null)} className="min-h-11 min-w-0 gap-2">
            <X size={16} />
            {t("wall.look.close")}
          </MyButton>
        </div>
      </div>
    </section>
  );
};

/**
 * The learners as the person running the class sees them, in the board's place: a small photo of each,
 * who is quiet or away and why, and one of them live. In the order of their names, so that nobody jumps
 * about while they are looked at.
 */
export const ClassWall: React.FC<{ controller: AiClassController; rounded?: boolean }> = ({ controller, rounded }) => {
  const { t } = useTranslation("aiClass");
  const { number } = useNumbers();
  const [shown, setShown] = useState<Shown>("all");
  const activeness = useActiveness(controller.serverNow);
  const { wall } = controller.assist;
  const { look, problem } = wall;
  const here = (controller.state.roster?.people ?? [])
    .filter((p) => p.here && !p.asks_in)
    .sort((a, b) => a.name.localeCompare(b.name) || a.identity.localeCompare(b.identity));
  const people = here.filter((p) => belongs(p, shown));
  const answered = here.filter((p) => p.now).length;
  const looked = look && here.find((p) => p.identity === look.identity);

  // The photos make room when a camera opens and spread out again after it: keep that learner in sight.
  const list = useRef<HTMLUListElement>(null);
  const lookedAt = useRef<string | null>(null);
  const seat = look?.identity ?? null;
  useEffect(() => {
    lookedAt.current = seat ?? lookedAt.current;
    const tile = [...(list.current?.children ?? [])].find((el) => (el as HTMLElement).dataset.seat === lookedAt.current);
    tile?.scrollIntoView({ block: "nearest" });
  }, [seat]);
  return (
    <section
      aria-label={t("wall.title")}
      className={cn("absolute inset-0 z-20 flex flex-col gap-3 bg-primary-50 p-3 sm:p-4", rounded && "rounded-2xl")}
    >
      <header className="flex shrink-0 flex-col gap-1">
        <div className="flex items-center justify-between gap-2">
          <h2 className="min-w-0 break-words text-title font-semibold text-foreground">{t("wall.title")}</h2>
          <MyButton type="button" buttonType="secondary" onClick={() => wall.setOpen(false)} className="min-h-11 min-w-0 gap-2">
            <Chalkboard size={18} />
            {t("wall.close")}
          </MyButton>
        </div>
        <p className="text-caption text-muted-foreground">
          {here.some((p) => p.now !== null)
            ? t("assist.roster.answering", { done: number(answered), here: number(here.length) })
            : t("wall.hint")}
        </p>
      </header>
      {problem && <Line tone="problem">{t(`wall.problem.${PROBLEMS.has(problem.reason) ? problem.reason : "fallback"}`, { name: problem.name })}</Line>}
      {here.length === 0 && !look ? (
        <EmptyState icon={UsersThree} title={t("assist.roster.empty")} className="flex-1" />
      ) : (
        <div className="flex min-h-0 flex-1 gap-3">
          {look && <LiveLook controller={controller} look={look} acts={looked ? activeness(looked) : null} />}
          <div className={cn("min-h-0 min-w-0 flex-1 flex-col gap-3", look ? "hidden sm:flex" : "flex")}>
            <ToggleGroup
              type="single"
              size="lg"
              value={shown}
              onValueChange={(next) => next && setShown(next as Shown)}
              aria-label={t("wall.show")}
              className="shrink-0 justify-start gap-1 overflow-x-auto p-0.5 sm:flex-wrap"
            >
              {SHOWN.map((which) => (
                <ToggleGroupItem
                  key={which}
                  value={which}
                  className="min-h-11 shrink-0 rounded-full border border-border bg-card px-4 text-body text-foreground data-[state=on]:border-primary-500 data-[state=on]:bg-primary-100 data-[state=on]:font-semibold data-[state=on]:text-foreground"
                >
                  {t(`wall.${which}`)}
                  <span className="tabular-nums">{number(here.filter((p) => belongs(p, which)).length)}</span>
                </ToggleGroupItem>
              ))}
            </ToggleGroup>
            <div
              // Focusable, so the photos can be scrolled from the keyboard.
              tabIndex={0}
              role="group"
              aria-label={t("wall.title")}
              className="min-h-0 flex-1 overflow-y-auto"
            >
              {people.length === 0 ? (
                <p className="py-6 text-center text-body text-muted-foreground">{t("wall.none")}</p>
              ) : (
                <ul
                  ref={list}
                  className={cn(
                    "grid grid-cols-2 gap-2 p-0.5 sm:gap-3",
                    look ? "lg:grid-cols-3 2xl:grid-cols-4" : "sm:grid-cols-4 xl:grid-cols-5 2xl:grid-cols-6",
                  )}
                >
                  {people.map((person) => {
                    const acts = activeness(person);
                    return (
                      <Tile
                        key={person.identity}
                        person={person}
                        label={acts?.label ?? ""}
                        why={acts?.why ?? ""}
                        watching={look?.identity === person.identity}
                        photo={wall.photo}
                        onPhoto={wall.onPhoto}
                        lookAt={wall.lookAt}
                      />
                    );
                  })}
                </ul>
              )}
            </div>
          </div>
        </div>
      )}
    </section>
  );
};
