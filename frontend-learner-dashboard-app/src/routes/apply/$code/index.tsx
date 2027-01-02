import { createFileRoute } from "@tanstack/react-router";
import { ApplyPage } from "../-components/apply-page";

export const Route = createFileRoute("/apply/$code/")({
  component: function ApplyRoute() {
    return <ApplyPage code={Route.useParams().code} />;
  },
});
