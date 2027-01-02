import { Suspense, lazy } from "react";
import { createFileRoute } from "@tanstack/react-router";
import { LayoutContainer } from "@/components/common/layout-container/layout-container";

// The Fees screen (installments, receipts, payment) loads only when it is opened.
const FeesScreen = lazy(() => import("@/components/fees/fees-screen"));

export const Route = createFileRoute("/fees/")({
  component: FeesRoute,
});

function FeesRoute() {
  return (
    <LayoutContainer>
      <Suspense fallback={null}>
        <FeesScreen />
      </Suspense>
    </LayoutContainer>
  );
}
