import { useCallback, useMemo, useState } from "react";
import { createFileRoute, useBlocker } from "@tanstack/react-router";
import { LinkBreak, SignOut, type Icon } from "@phosphor-icons/react";
import axios from "axios";
import { useTranslation } from "react-i18next";
import { z } from "zod";

import { AiClassScreen } from "@/components/ai-class/AiClassScreen";
import { EmptyState } from "@/components/design-system/states";
import { useAiClass } from "@/hooks/useAiClass";
import { createAssistApi, replayOf } from "@/lib/ai-class/api";

/**
 * Where a member of staff runs an AI class with the AI teacher. They come from
 * the admin app (`Run this class`), which asks the server for a ticket for
 * this one class and opens `/ai-class-assist?c=<class>#t=<ticket>`. Nobody is
 * signed in to the learner app here: the ticket is the whole pass. The route
 * is on the root's public list.
 */
export const Route = createFileRoute("/ai-class-assist/")({
  validateSearch: z.object({ c: z.string().catch("") }),
  component: AssistPage,
});

const KEPT = "ai-class-assist:";

/**
 * The ticket from the link, taken out of the address at once (it is a pass:
 * it should not stay in the address bar or in anything that records
 * addresses) and kept for this tab only, so that loading the page again
 * does not lose the class.
 */
function takeTicket(scheduleId: string): string {
  if (typeof window === "undefined" || !scheduleId) return "";
  const found = /(?:^#|&)t=([^&]+)/.exec(window.location.hash);
  let kept = "";
  try {
    if (found?.[1]) {
      kept = decodeURIComponent(found[1]);
      window.sessionStorage.setItem(KEPT + scheduleId, kept);
    } else {
      kept = window.sessionStorage.getItem(KEPT + scheduleId) ?? "";
    }
  } catch {
    /* no storage here: the ticket lives as long as this page does */
  }
  if (found) window.history.replaceState(window.history.state, "", window.location.pathname + window.location.search);
  return kept;
}

const Plain: React.FC<{ icon: Icon; title: string; body: string }> = ({ icon, title, body }) => (
  <div className="fixed inset-0 z-40 grid place-items-center bg-canvas p-4 text-foreground">
    <EmptyState compact icon={icon} title={title} description={body} className="max-w-md rounded-2xl border border-border bg-card p-6 shadow-md" />
  </div>
);

function AssistPage() {
  const { t } = useTranslation("aiClass");
  const { c: scheduleId } = Route.useSearch();
  const [ticket] = useState(() => takeTicket(scheduleId));
  if (!scheduleId || !ticket) {
    return <Plain icon={LinkBreak} title={t("assist.link.title")} body={t("assist.link.body")} />;
  }
  return <AssistClass scheduleId={scheduleId} ticket={ticket} />;
}

function AssistClass({ scheduleId, ticket }: { scheduleId: string; ticket: string }) {
  const { t } = useTranslation("aiClass");
  // One object for the whole visit: another one would start it over.
  const api = useMemo(() => createAssistApi(ticket, axios), [ticket]);
  const controller = useAiClass({ scheduleId, api });
  const loadReplay = useCallback(() => replayOf(api, scheduleId), [api, scheduleId]);
  const [gone, setGone] = useState(false);
  const inClass = controller.stage === "in";

  // Closing the tab in the middle of a class asks first: the room would lose whoever runs it.
  useBlocker({ shouldBlockFn: () => false, enableBeforeUnload: inClass });

  const exit = useCallback(() => {
    // The admin app opened this tab, so it can close itself; a browser that will not is told below.
    window.close();
    setGone(true);
  }, []);

  if (gone) return <Plain icon={SignOut} title={t("assist.closed.title")} body={t("assist.closed.body")} />;
  return <AiClassScreen controller={controller} onExit={exit} exitLabel={t("assist.close")} loadReplay={loadReplay} />;
}
