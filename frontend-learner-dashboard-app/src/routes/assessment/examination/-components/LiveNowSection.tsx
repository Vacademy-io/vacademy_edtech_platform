import { useEffect, useState } from "react";
import { useTranslation } from "react-i18next";
import { assessmentTypes, Assessment } from "@/types/assessment";
import { fetchAssessmentData } from "../-utils.ts/useFetchAssessment";
import { AssessmentCard } from "./AssessmentCard";

/** Enough to act on without pushing the folders off the screen. */
const SHOWN = 3;

/**
 * Tests open right now, from every folder and from no folder, above the folder rows:
 * a student can join one without knowing which folder it sits in. Draws nothing while
 * loading, when nothing is live, or when the list fails (the folder rows still work).
 */
export const LiveNowSection = ({
  assessment_types,
}: {
  assessment_types: "HOMEWORK" | "ASSESSMENT";
}) => {
  const { t } = useTranslation("assessment");
  const [live, setLive] = useState<{ items: Assessment[]; total: number }>({
    items: [],
    total: 0,
  });

  useEffect(() => {
    let cancelled = false;
    (async () => {
      try {
        const data = await fetchAssessmentData(
          0,
          SHOWN,
          assessmentTypes.LIVE,
          assessment_types
        );
        if (cancelled || !data || !Array.isArray(data.content)) return;
        setLive({ items: data.content, total: data.total_elements ?? 0 });
      } catch {
        // The folder rows below still lead to every test.
      }
    })();
    return () => {
      cancelled = true;
    };
  }, [assessment_types]);

  if (live.items.length === 0) return null;
  const hidden = Math.max(live.total - live.items.length, 0);

  return (
    <section className="flex flex-col gap-4" aria-label={t("scheduleTest.folders.liveNowTitle")}>
      <div className="flex items-center gap-2">
        <span
          aria-hidden="true"
          className="size-2.5 rounded-full bg-success-500 motion-safe:animate-pulse"
        />
        <h2 className="text-h3 font-semibold text-foreground">
          {t("scheduleTest.folders.liveNowTitle")}
        </h2>
      </div>
      {live.items.map((assessment) => (
        <AssessmentCard
          key={assessment.assessment_id}
          assessmentInfo={assessment}
          assessmentType={assessmentTypes.LIVE}
          assessment_types={assessment_types}
        />
      ))}
      {hidden > 0 ? (
        <p className="text-caption text-muted-foreground">
          {t("scheduleTest.folders.moreLive", { count: hidden })}
        </p>
      ) : null}
    </section>
  );
};
