import { createFileRoute, useParams } from "@tanstack/react-router";
import { useTranslation } from "react-i18next";
import { BookOpenText } from "@phosphor-icons/react";
import { CoveredList } from "@/components/syllabus/CoveredList";
import { ModuleScaffold } from "../../-components/ModuleScaffold";
import { useChildSyllabusCovered, useChildren } from "../../-hooks/use-parent-child";

export const Route = createFileRoute("/parent/child/$childId/syllabus-covered/")({
  component: SyllabusCoveredScreen,
});

/**
 * "Covered in class": the syllabus portions each of the child's batches
 * covered, by date. Only dates and portions — never a pace status.
 *
 * The home tile only appears when the endpoint answers shown:true, so the
 * "school hasn't turned this on" state is just for a stale or shared link.
 */
function SyllabusCoveredScreen() {
  const { childId } = useParams({ from: "/parent/child/$childId/syllabus-covered/" });
  const { t } = useTranslation("parent");
  const { t: tSyllabus } = useTranslation("syllabusProgress");
  const { data, isLoading, isError, refetch } = useChildSyllabusCovered(childId);
  // Cached picker list: gives each batch its course name for the heading.
  const { data: children } = useChildren();

  const child = children?.find((c) => c.childUserId === childId);
  const childName = child?.fullName || t("common.yourChild");
  const batchNames = new Map(
    (child?.enrollments ?? []).map((e) => [e.packageSessionId, e.batchName]),
  );

  const off = data?.shown === false;
  const batches = data?.shown === true ? data.batches : [];
  const many = batches.length > 1;

  return (
    <ModuleScaffold
      childId={childId}
      title={t("tiles.syllabusCovered")}
      icon="syllabusCovered"
      summary={off ? undefined : t("syllabusCovered.summary", { name: childName })}
      isLoading={isLoading}
      isError={isError}
      onRetry={() => refetch()}
      isEmpty={!isLoading && !isError && batches.length === 0}
      emptyIcon={BookOpenText}
      emptyTitle={off ? t("syllabusCovered.offTitle") : tSyllabus("covered.emptyTitle")}
      emptyBody={off ? t("syllabusCovered.offBody") : tSyllabus("covered.emptyBody")}
    >
      <div className="flex flex-col gap-section">
        {batches.map((batch, idx) => (
          <CoveredList
            key={batch.package_session_id ?? idx}
            batch={batch}
            heading={
              many
                ? (batch.package_session_id
                    ? batchNames.get(batch.package_session_id)
                    : undefined) || batch.syllabus
                : undefined
            }
          />
        ))}
      </div>
    </ModuleScaffold>
  );
}
