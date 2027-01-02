import { lazy, Suspense } from "react";
import { createFileRoute } from "@tanstack/react-router";

import RootNotFoundComponent from "@/components/core/default-not-found";

/**
 * Development only: the AI class screen from a recording or against a test
 * server (`/dev/ai-class#mode=replay&seat=amit&speed=4&from=0`). A production
 * build has the not-found page here and none of the preview's code.
 */
const AiClassPreview = import.meta.env.DEV ? lazy(() => import("@/components/ai-class/preview/AiClassPreview")) : null;

export const Route = createFileRoute("/dev/ai-class/")({
  component: DevAiClassPage,
});

function DevAiClassPage() {
  if (!AiClassPreview) return <RootNotFoundComponent />;
  return (
    <Suspense fallback={null}>
      <AiClassPreview />
    </Suspense>
  );
}
