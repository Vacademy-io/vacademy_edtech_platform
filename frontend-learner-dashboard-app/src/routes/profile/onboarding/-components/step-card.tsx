import type { Icon } from "@phosphor-icons/react";
import type { ReactNode } from "react";
import { ModernCard } from "@/components/design-system/modern-card";

/** The shell every kind of onboarding step sits in. */
export const StepCard = ({
  icon: StepIcon,
  title,
  subtitle,
  children,
}: {
  icon: Icon;
  title: string;
  subtitle?: string | null;
  children: ReactNode;
}) => (
  <ModernCard
    variant="glass"
    padding="lg"
    rounded="lg"
    className="border border-white/40 bg-white/90 shadow-lg backdrop-blur-md"
  >
    <div className="mb-6 flex items-start gap-3">
      <div className="flex size-10 shrink-0 items-center justify-center rounded-xl bg-primary-50 ring-1 ring-primary-200/60">
        <StepIcon className="size-5 text-primary-600" weight="fill" />
      </div>
      <div className="min-w-0">
        <h2 className="text-lg font-semibold leading-tight text-neutral-800">{title}</h2>
        {subtitle && (
          <p className="mt-0.5 whitespace-pre-line text-sm text-neutral-500">{subtitle}</p>
        )}
      </div>
    </div>
    {children}
  </ModernCard>
);
