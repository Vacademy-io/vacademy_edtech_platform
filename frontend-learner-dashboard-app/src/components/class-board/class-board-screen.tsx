import { useMemo } from "react";
import { useTranslation } from "react-i18next";
import { ChalkboardSimple, WifiSlash } from "@phosphor-icons/react";
import { EmptyState, ErrorState, LoadingState } from "@/components/design-system/states";
import { parseBoardScene } from "./board-scene";
import BoardViewer from "./board-viewer";
import { useIsOnline, useLearnerBoard } from "./use-class-boards";

interface ClassBoardScreenProps {
  boardId: string | undefined;
  onBack: () => void;
}

/**
 * One shared class board, full screen. Whatever goes wrong — the board is no
 * longer shared, was never saved, cannot be read, or the device is offline —
 * the learner gets one calm sentence and a way back, never a broken canvas.
 */
export default function ClassBoardScreen({ boardId, onBack }: ClassBoardScreenProps) {
  const { t } = useTranslation("classBoard");
  const online = useIsOnline();
  const query = useLearnerBoard(boardId);
  const data = query.data;
  const sceneJson = data?.available ? data.scene_json : undefined;
  const board = useMemo(() => parseBoardScene(sceneJson), [sceneJson]);
  const back = { label: t("viewer.back"), onClick: onBack };

  let body: React.ReactNode;
  if (!boardId) {
    body = <EmptyState icon={ChalkboardSimple} title={t("unavailable.title")} description={t("unavailable.description")} action={back} />;
  } else if (query.isPending && !online) {
    body = <EmptyState icon={WifiSlash} title={t("offline.title")} description={t("offline.description")} action={back} />;
  } else if (query.isPending) {
    body = (
      <div className="flex size-full items-center justify-center" role="status" aria-label={t("viewer.loading")}>
        <LoadingState variant="inline" />
      </div>
    );
  } else if (query.isError) {
    body = (
      <ErrorState
        title={t("error.title")}
        message={online ? t("error.description") : t("offline.description")}
        variant="block"
        onRetry={() => void query.refetch()}
      />
    );
  } else if (!data?.available || board.status === "unreadable") {
    body = <EmptyState icon={ChalkboardSimple} title={t("unavailable.title")} description={t("unavailable.description")} action={back} />;
  } else if (board.status === "empty") {
    body = <EmptyState icon={ChalkboardSimple} title={t("empty.title")} description={t("empty.description")} action={back} />;
  } else {
    return (
      <div className="fixed inset-0 z-40 bg-white">
        <BoardViewer board={board} name={data.name?.trim() || t("entry.untitled")} onBack={onBack} />
      </div>
    );
  }
  return (
    <div className="fixed inset-0 z-40 flex items-center justify-center bg-white p-6">{body}</div>
  );
}
