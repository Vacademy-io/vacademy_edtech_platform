import { Badge } from "@/components/ui/badge";
import { TabsList, TabsTrigger } from "@/components/ui/tabs";
import { assessmentTypes } from "@/types/assessment";
import { PlayCircle, CalendarDots, ClockCounterClockwise } from "@phosphor-icons/react";
import { cn } from "@/lib/utils";
import { VIVID_TAB, VIVID_TAB_COUNT } from "@/components/design-system/play/tones";
import { CORP_TAB, CORP_TABS_LIST, CORP_TAB_COUNT } from "@/components/design-system/corporate/recipes";
import { DFLT_TAB, DFLT_TABS_LIST, DFLT_TAB_COUNT } from "@/components/design-system/default-look/recipes";
import { useTranslation } from "react-i18next";
import { useEffect, useRef } from "react";

const tabIcons = {
  [assessmentTypes.LIVE]: PlayCircle,
  [assessmentTypes.UPCOMING]: CalendarDots,
  [assessmentTypes.PAST]: ClockCounterClockwise,
};

const tabLabelKeys: Record<string, string> = {
  [assessmentTypes.LIVE]: "scheduleTest.tabs.live",
  [assessmentTypes.UPCOMING]: "scheduleTest.tabs.upcoming",
  [assessmentTypes.PAST]: "scheduleTest.tabs.past",
};

const ScheduleTestTabList = ({
  selectedTab,
  totalAssessments,
}: {
  selectedTab: string;
  totalAssessments: { [key: string]: number };
}) => {
  const { t } = useTranslation("assessment");
  const stripRef = useRef<HTMLDivElement>(null);
  const counts = Object.values(assessmentTypes).map((type) => totalAssessments[type]).join();

  // Keep the selected tab whole inside the sideways-scrolling strip. This moves the
  // strip only, never the page, so opening the screen stays where it is.
  useEffect(() => {
    const strip = stripRef.current;
    const tab = strip?.querySelector<HTMLElement>('[role="tab"][data-state="active"]');
    if (!strip || !tab || strip.scrollWidth <= strip.clientWidth) return;
    const stripBox = strip.getBoundingClientRect();
    const tabBox = tab.getBoundingClientRect();
    const overBy =
      tabBox.left < stripBox.left
        ? tabBox.left - stripBox.left
        : Math.max(0, tabBox.right - stripBox.right);
    if (overBy === 0) return;
    const reduceMotion = window.matchMedia?.("(prefers-reduced-motion: reduce)").matches;
    strip.scrollBy({ left: overBy, behavior: reduceMotion ? "auto" : "smooth" });
  }, [selectedTab, counts]);

  return (
    <div ref={stripRef} className="no-scrollbar flex items-center pb-4 overflow-x-auto">
      <TabsList className={cn("h-auto p-1 bg-muted w-max min-w-full shrink-0 sm:w-auto sm:min-w-0", CORP_TABS_LIST, "corp:sm:w-full", DFLT_TABS_LIST)}>
        {Object.values(assessmentTypes).map((type) => {
          const Icon = tabIcons[type as assessmentTypes];
          const count = totalAssessments[type];
          return (
            <TabsTrigger
              key={type}
              value={type}
              className={cn(
                "flex items-center gap-1 px-2 py-2 text-sm sm:gap-2 sm:px-4 font-medium transition-all data-[state=active]:bg-background data-[state=active]:text-foreground data-[state=active]:shadow-sm",
                "flex-1 sm:flex-none justify-center",
                // Play proper: the open tab is filled with the brand colour
                "group",
                VIVID_TAB,
                CORP_TAB,
                "corp:sm:px-0.5",
                DFLT_TAB
              )}
            >
              <Icon className="w-4 h-4" />
              <span>
                {t(tabLabelKeys[type as assessmentTypes])}
              </span>
              {count > 0 && (
                <Badge
                  variant="secondary"
                  className={cn(
                    "rounded-full sm:ms-1 px-2 py-0.5 text-caption h-5 min-w-5 flex items-center justify-center bg-primary/10 text-primary hover:bg-primary/20",
                    VIVID_TAB_COUNT,
                    CORP_TAB_COUNT,
                    "corp:hover:bg-muted",
                    DFLT_TAB_COUNT,
                    "dflt:hover:bg-primary-50"
                  )}
                >
                  {count}
                </Badge>
              )}
            </TabsTrigger>
          );
        })}
      </TabsList>
    </div>
  );
};

export default ScheduleTestTabList;
