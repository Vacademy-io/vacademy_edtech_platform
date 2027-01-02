import { createFileRoute, useParams } from "@tanstack/react-router";
import { useTranslation } from "react-i18next";
import { ChatCircleText } from "@phosphor-icons/react";
import { ModuleScaffold } from "../../-components/ModuleScaffold";
import { ClassFeedbackList } from "@/components/class-feedback/ClassFeedbackList";
import { useChildClassFeedback, useChildOverview } from "../../-hooks/use-parent-child";

export const Route = createFileRoute("/parent/child/$childId/class-feedback/")({
  component: ClassFeedbackScreen,
});

function ClassFeedbackScreen() {
  const { childId } = useParams({ from: "/parent/child/$childId/class-feedback/" });
  const { t } = useTranslation("parent");
  const overview = useChildOverview(childId);
  const { data, isLoading, isError, refetch } = useChildClassFeedback(childId);

  const childName = overview.data?.child?.fullName || t("common.yourChild");
  const items = data ?? [];

  return (
    <ModuleScaffold
      childId={childId}
      title={t("tiles.classFeedback")}
      icon="classFeedback"
      summary={t("classFeedback.summary", { name: childName, count: items.length })}
      isLoading={isLoading}
      isError={isError}
      onRetry={() => refetch()}
      isEmpty={items.length === 0}
      emptyIcon={ChatCircleText}
      emptyTitle={t("classFeedback.emptyTitle")}
      emptyBody={t("classFeedback.emptyBody")}
    >
      <ClassFeedbackList
        items={items}
        labels={{
          covered: t("classFeedback.covered"),
          improvement: t("classFeedback.improvement"),
          homework: t("classFeedback.homework"),
          by: t("classFeedback.by"),
          fallbackTitle: t("classFeedback.fallbackTitle"),
        }}
      />
    </ModuleScaffold>
  );
}
