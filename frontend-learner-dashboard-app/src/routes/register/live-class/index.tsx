import { createFileRoute } from "@tanstack/react-router";
import LiveClassRegistrationPage from "./-components/LiveClassRegistrationPage";
import {
  pickUtmSearchParams,
  type UtmSearchParams,
} from "@/lib/utm-search-params";

interface liveClassParams extends UtmSearchParams {
  sessionId: string;
  // Registration id from a registrant's personal join link (confirmation /
  // reminder message): recognises them on any device without the form.
  rid?: string;
}

export const Route = createFileRoute("/register/live-class/")({
  component: RouteComponent,
  validateSearch: (search: Record<string, unknown>): liveClassParams => {
    return {
      sessionId: search.sessionId as string,
      ...(typeof search.rid === "string" && search.rid
        ? { rid: search.rid }
        : {}),
      // Carried through so the router does not strip the campaign off the URL
      // before the institute's tag manager reads it — see utm-search-params.
      ...pickUtmSearchParams(search),
    };
  },
});
function RouteComponent() {
  return <LiveClassRegistrationPage />;
}
