import { createFileRoute } from "@tanstack/react-router";
import { LiveClassView } from "./-components/LiveClassView";

// The page itself lives in -components/LiveClassView.tsx so this route file stays
// tiny: a route file that exports anything its component uses is not code-split,
// and the whole live-class screen then loads with the app instead of on demand.
export const Route = createFileRoute("/study-library/live-class/")({
  component: RouteComponent,
});

function RouteComponent() {
  return <LiveClassView />;
}
