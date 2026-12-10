import { createFileRoute } from "@tanstack/react-router";
import { useQuery } from "@tanstack/react-query";
import { useTranslation } from "react-i18next";
import { ChatCircleText } from "@phosphor-icons/react";
import { LayoutContainer } from "@/components/common/layout-container/layout-container";
import { LoadingState, ErrorState, EmptyState } from "@/components/design-system/states";
import { ClassFeedbackList } from "@/components/class-feedback/ClassFeedbackList";
import { fetchMyClassFeedback } from "@/services/class-feedback";
import { getInstituteId } from "@/utils/study-library/get-list-from-stores/getPackageSessionId";

export const Route = createFileRoute("/class-feedback/")({
  component: ClassFeedbackPage,
});

function ClassFeedbackPage() {
  const { t } = useTranslation("parent");
  const { data, isLoading, isError, refetch } = useQuery({
    queryKey: ["my-class-feedback"],
    queryFn: async () => fetchMyClassFeedback((await getInstituteId()) as string),
  });
  const items = data ?? [];

  return (
    <LayoutContainer>
      <div className="mx-auto flex w-full max-w-2xl flex-col gap-4 p-4">
        <h1 className="text-h3 font-semibold text-foreground">{t("tiles.classFeedback")}</h1>
        {isLoading ? (
          <LoadingState variant="list" />
        ) : isError ? (
          <ErrorState
            title={t("common.errorTitle")}
            message={t("common.errorBody")}
            onRetry={() => refetch()}
          />
        ) : items.length === 0 ? (
          <EmptyState
            icon={ChatCircleText}
            title={t("classFeedback.emptyTitle")}
            description={t("classFeedback.emptyBody")}
          />
        ) : (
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
        )}
      </div>
    </LayoutContainer>
  );
}
