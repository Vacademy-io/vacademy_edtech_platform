import { useCallback, useEffect, useMemo, useState } from "react";
import { createFileRoute } from "@tanstack/react-router";
import axios from "axios";
import { z } from "zod";

import { MeetScreen } from "@/components/ai-class/MeetScreen";
import { useAiClass } from "@/hooks/useAiClass";
import { createHostedApi, replayOf } from "@/lib/ai-class/api";
import { linkToMeeting } from "@/lib/ai-class/meeting";
import { browserName, takeTicket } from "@/lib/ai-class/ticket";

/**
 * The AI teacher inside a meeting (Vacademy Meet). The meeting's plugin opens
 * `/ai-class-meet?c=<class>#t=<ticket>` in its own window; the ticket came with
 * the person's way into the meeting and is their whole pass. Nobody is signed
 * in to the learner app here. The route is on the root's public list.
 */
export const Route = createFileRoute("/ai-class-meet/")({
  validateSearch: z.object({ c: z.string().catch("") }),
  component: MeetPage,
});

function MeetPage() {
  const { c: scheduleId } = Route.useSearch();
  const [ticket] = useState(() => takeTicket("ai-class-meet:", scheduleId));
  // Nothing to say to anybody without a ticket: the page stays empty.
  return scheduleId && ticket ? <MeetClass scheduleId={scheduleId} ticket={ticket} /> : null;
}

function MeetClass({ scheduleId, ticket }: { scheduleId: string; ticket: string }) {
  // One object of each for the whole visit: another one would start it over.
  const [device] = useState(() => browserName());
  const api = useMemo(() => createHostedApi(ticket, axios, device), [ticket, device]);
  const [meeting] = useState(() => linkToMeeting());
  useEffect(() => meeting.open(), [meeting]);
  const controller = useAiClass({ scheduleId, api, meeting });
  const loadReplay = useCallback(() => replayOf(api, scheduleId), [api, scheduleId]);
  return (
    <MeetScreen controller={controller} onNews={meeting.tell} onClose={meeting.close} onLowerHand={meeting.lowerHand} loadReplay={loadReplay} />
  );
}
