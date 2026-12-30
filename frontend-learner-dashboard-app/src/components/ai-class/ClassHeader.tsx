import { Fire, Record, Star, UsersThree } from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";

import type { AiClassController } from "@/lib/ai-class/controller";
import { cn } from "@/lib/utils";

import { DeviceCheck } from "./DeviceCheck";
import { useNumbers } from "./use-numbers";

/** The class, the topic, how far the lesson is, and this learner's points. `replay`: it is over and watched again. */
export const ClassHeader: React.FC<{ controller: AiClassController; cameraInUse?: boolean; replay?: boolean; children?: React.ReactNode }> = ({ controller, cameraInUse, replay, children }) => {
  const { t } = useTranslation("aiClass");
  const { number } = useNumbers();
  const { state, details, meeting } = controller;
  const { progress, you, people, phase } = state;
  const title = details?.title ?? state.info?.title ?? "";
  const topic = progress && phase !== "lobby"
    ? t("header.topic", { index: progress.topic_index + 1, count: progress.topic_count, title: progress.topic_title })
    : null;
  return (
    <header className="shrink-0 border-b border-border bg-card pt-safe">
      <div className={cn("flex items-center gap-3 px-3 sm:px-5", meeting ? "min-h-11" : "min-h-14")}>
        <div className="min-w-0 flex-1">
          {/* A meeting has the name of the class above it already, and little height for one more line. */}
          <h1 className={cn("truncate text-body font-semibold text-foreground sm:text-subtitle sm:font-semibold", meeting && topic && "sr-only")}>{title}</h1>
          {topic && <p className="truncate text-caption text-muted-foreground sm:text-body">{topic}</p>}
        </div>
        {you && you.streak > 1 && (
          <span
            key={`s${you.streak}`}
            className="hidden items-center gap-1 rounded-full bg-warning-100 px-3 py-1 text-body font-semibold tabular-nums text-foreground motion-safe:animate-in motion-safe:zoom-in-75 sm:inline-flex"
          >
            <Fire size={16} weight="fill" className="text-warning-600" aria-hidden="true" />
            <span aria-hidden="true">{number(you.streak)}</span>
            <span className="sr-only">{t("header.streak", { count: you.streak })}</span>
          </span>
        )}
        {you && (
          <span
            key={`p${you.points}`}
            className="inline-flex items-center gap-1 rounded-full bg-primary-50 px-3 py-1 text-body font-bold tabular-nums text-foreground motion-safe:animate-in motion-safe:zoom-in-75"
          >
            <Star size={16} weight="fill" className="text-primary-500" aria-hidden="true" />
            <span aria-hidden="true">{number(you.points)}</span>
            <span className="sr-only">{t("header.points", { count: you.points, points: number(you.points) })}</span>
          </span>
        )}
        {state.snapshotSeen && (
          <span className="inline-flex items-center gap-1 text-body font-semibold tabular-nums text-muted-foreground" title={t("header.people", { count: people })}>
            <UsersThree size={18} aria-hidden="true" />
            <span aria-hidden="true">{number(people)}</span>
            <span className="sr-only">{t("header.people", { count: people })}</span>
          </span>
        )}
        {!replay && details?.recorded && (
          <span className="inline-flex items-center gap-1 text-caption font-semibold text-muted-foreground" title={t("replay.notice")}>
            <Record size={16} weight="fill" className="text-danger-500" aria-hidden="true" />
            <span className="hidden sm:inline" aria-hidden="true">{t("replay.on")}</span>
            <span className="sr-only">{t("replay.notice")}</span>
          </span>
        )}
        {!replay && !controller.meeting && <DeviceCheck controller={controller} cameraInUse={cameraInUse} compact />}
        {children}
      </div>
      <div
        role="progressbar"
        aria-label={t("header.progress")}
        aria-valuemin={0}
        aria-valuemax={100}
        aria-valuenow={progress?.percent ?? 0}
        className="h-1 w-full bg-muted"
      >
        <div
          className="h-full rounded-e-full bg-primary-500 transition-all duration-700 ease-out-soft"
          // Dynamic: how much of the lesson is done.
          style={{ width: `${progress?.percent ?? 0}%` }}
        />
      </div>
      {state.staff && !meeting && <p className="bg-info-50 px-4 py-1 text-center text-caption text-foreground">{t(state.assistant ? "header.assistant" : "header.staff")}</p>}
    </header>
  );
};
