import { LayoutContainer } from "@/components/common/layout-container/layout-container";
import { createFileRoute } from "@tanstack/react-router";
import { Helmet } from "react-helmet";
import { useEffect, useMemo, useState } from "react";
import { useNavHeadingStore } from "@/stores/layout-container/useNavHeadingStore";
import {
  format,
  startOfDay,
  subDays,
  subMonths,
  subYears,
} from "date-fns";
import { formatDate } from "@/lib/format-date";
import {
  Popover,
  PopoverContent,
  PopoverTrigger,
} from "@/components/ui/popover";
import { Calendar } from "@/components/ui/calendar";
import { CalendarBlank, CaretDown, CalendarX, Fire } from "@phosphor-icons/react";
import { cn } from "@/lib/utils";
import { EmptyState, ErrorState, LoadingState } from "@/components/design-system/states";
import { MyPagination } from "@/components/design-system/pagination";
import {
  fetchAttendanceReport,
  StudentAttendanceApi,
} from "@/services/attendance/getAttendanceReport";
import {
  BatchData,
  BatchType,
  useGetBatchesQuery,
} from "@/services/get-batches";
import { useQuery } from "@tanstack/react-query";
import { isNullOrEmptyOrUndefined } from "@/lib/utils";
import { computeAttendanceStats } from "@/services/attendance/useAttendanceStats";
import { getTerminology, getTerminologyPlural } from "@/components/common/layout-container/sidebar/utils";
import { ContentTerms, SystemTerms } from "@/types/naming-settings";
import { useTranslation } from "react-i18next";
import { loadPackageSessionIds } from "@/utils/study-library/get-list-from-stores/getPackageSessionId";

export const Route = createFileRoute("/learning-centre/attendance/")({
  component: RouteComponent,
});

function RouteComponent() {
  const { t } = useTranslation("miscRoutesB");
  const { setNavHeading } = useNavHeadingStore();
  useEffect(() => {
    setNavHeading(t("learningCentreAttendance.navHeading"));
  }, [setNavHeading, t]);

  const [dateRange, setDateRange] = useState<{ from?: Date; to?: Date }>({});
  const [selectedBatchId, setSelectedBatchId] = useState<string | null>(null);
  const { data: batches } = useGetBatchesQuery();
  // The learner's own enrolled batches; null until loaded. The institute-wide
  // batch list must never reach this dropdown unfiltered.
  const [ownBatchIds, setOwnBatchIds] = useState<string[] | null>(null);
  useEffect(() => {
    let active = true;
    loadPackageSessionIds((ids) => {
      if (active) setOwnBatchIds(ids);
    });
    return () => {
      active = false;
    };
  }, []);

  const allBatchesLabel = t("learningCentreAttendance.filters.allBatches", {
    batches: getTerminologyPlural(ContentTerms.Batch, SystemTerms.Batch),
  });
  const liveClass = getTerminology(ContentTerms.LiveSession, SystemTerms.LiveSession);
  const liveClasses = getTerminologyPlural(ContentTerms.LiveSession, SystemTerms.LiveSession);

  // Extract batch options for dropdown
  const batchOptions = useMemo(() => {
    if (!batches || !Array.isArray(batches) || !ownBatchIds)
      return [{ label: allBatchesLabel, value: null }];

    const own = new Set(ownBatchIds);
    const extractedBatches = batches.flatMap((batchData: BatchData) =>
      batchData.batches
        .filter((batch: BatchType) => own.has(batch.package_session_id))
        .map((batch: BatchType) => ({
          label: batch.invite_code ? `${batch.batch_name} (${batch.invite_code})` : batch.batch_name,
          value: batch.package_session_id,
        }))
    );

    return [{ label: allBatchesLabel, value: null }, ...extractedBatches];
  }, [batches, ownBatchIds, allBatchesLabel]);

  // Set the first batch as default when batches are loaded
  useEffect(() => {
    if (batchOptions.length > 1 && selectedBatchId === null) {
      // Set the first actual batch (skip `All ${getTerminologyPlural(ContentTerms.Batch, SystemTerms.Batch)}` option)
      const firstBatch = batchOptions[1];
      if (firstBatch && firstBatch.value) {
        setSelectedBatchId(firstBatch.value);
      }
    }
  }, [batchOptions, selectedBatchId]);

  const {
    data: attendanceData,
    isLoading,
    error,
  } = useQuery({
    queryKey: ["ATTENDANCE_DATA", selectedBatchId, dateRange],
    queryFn: async () => {
      // Use date range if provided, otherwise use wide range
      const startDate = dateRange.from
        ? format(dateRange.from, "yyyy-MM-dd")
        : format(new Date(0), "yyyy-MM-dd"); // Unix epoch start
      const endDate = dateRange.to
        ? format(dateRange.to, "yyyy-MM-dd")
        : format(new Date(), "yyyy-MM-dd");

      const response = await fetchAttendanceReport({
        startDate,
        endDate,
        batchId: selectedBatchId || "",
      });

      return response as StudentAttendanceApi;
    },
    enabled: !!selectedBatchId, // Only run query when we have a selected batch ID
    staleTime: 5 * 60 * 1000, // 5 minutes
    gcTime: 10 * 60 * 1000, // 10 minutes
  });

  // const [rowSelections, setRowSelections] = useState<Record<number, boolean>>(
  //   {}
  // );

  const pageSize = 10;
  const [page, setPage] = useState(0);

  const totalPages = Math.max(
    1,
    Math.ceil((attendanceData?.schedules?.length ?? 0) / pageSize)
  );

  useEffect(() => {
    if (page >= totalPages) setPage(totalPages - 1);
  }, [page, totalPages]);

  // Latest class first: the report arrives in no particular order.
  const orderedSchedules = useMemo(() => {
    const rows = attendanceData?.schedules;
    if (!rows) return rows;
    const key = (r: { meetingDate?: string | null; startTime?: string | null }) =>
      `${r.meetingDate ?? ""}T${r.startTime ?? ""}`;
    return [...rows].sort((a, b) => key(b).localeCompare(key(a)));
  }, [attendanceData]);

  const paginatedData = useMemo(() => {
    const start = page * pageSize;
    return orderedSchedules?.slice(start, start + pageSize);
  }, [orderedSchedules, page]);

  // const allRowsSelected =
  //   !isNullOrEmptyOrUndefined(paginatedData) &&
  //   paginatedData?.every((_, idx) => rowSelections[idx]);

  // const toggleSelectAll = (checked: boolean) => {
  //   if (checked) {
  //     const sel: Record<number, boolean> = {};
  //     paginatedData?.forEach((_, idx) => {
  //       sel[idx] = true;
  //     });
  //     setRowSelections(sel);
  //   } else {
  //     setRowSelections({});
  //   }
  // };

  // const toggleRowSelection = (id: number, checked: boolean) => {
  //   console.log(id, checked);
  //   setRowSelections((prev) => {
  //     const newSel = { ...prev };
  //     if (checked) newSel[id] = true;
  //     else delete newSel[id];
  //     return newSel;
  //   });
  // };

  const clearFilters = () => {
    setDateRange({});
    setSelectedBatchId(null);
  };

  const selectedBatchLabel = useMemo(() => {
    if (!selectedBatchId) return allBatchesLabel;
    const selectedBatch = batchOptions.find(
      (option) => option.value === selectedBatchId
    );
    return selectedBatch?.label || allBatchesLabel;
  }, [selectedBatchId, batchOptions, allBatchesLabel]);

  const attendanceStats = useMemo(() => {
    if (!attendanceData?.schedules) return null;
    return computeAttendanceStats(attendanceData.schedules);
  }, [attendanceData]);

  return (
    <LayoutContainer>
      <Helmet>
        <title>{document?.title || t("learningCentreAttendance.pageTitle")}</title>
        <meta
          name="description"
          content={t("learningCentreAttendance.metaDescription", {
            liveClasses: getTerminologyPlural(ContentTerms.LiveSession, SystemTerms.LiveSession),
            sessions: getTerminologyPlural(ContentTerms.Session, SystemTerms.Session),
          })}
        />
      </Helmet>

      <div className="flex flex-col gap-4">
        {/* Summary Stats */}
        <div className="grid grid-cols-2 gap-3 md:grid-cols-4">
          <div data-dflt-card="" className="rounded-lg border border-neutral-200 bg-white p-3 text-center corp:flex dflt:flex corp:flex-col-reverse dflt:flex-col-reverse corp:justify-end dflt:justify-end corp:gap-1 dflt:gap-1 corp:rounded-xl corp:p-4 dflt:p-4 corp:text-start dflt:text-start corp:shadow-xs">
            {isLoading ? (
              <div className="mx-auto h-8 w-12 animate-pulse rounded bg-neutral-100 corp:mx-0 dflt:mx-0" />
            ) : (
              <div
                className={cn(
                  "text-2xl font-bold tabular-nums corp:font-semibold",
                  (attendanceStats?.attendancePercentage ?? 0) >= 75
                    ? "text-success-600"
                    : (attendanceStats?.attendancePercentage ?? 0) >= 50
                      ? "text-warning-600"
                      : "text-danger-600",
                )}
              >
                {attendanceStats?.attendancePercentage ?? 0}%
              </div>
            )}
            <div className="mt-1 text-xs text-neutral-500 corp:mt-0 dflt:mt-0 corp:text-sm corp:text-muted-foreground dflt:text-muted-foreground">{t("learningCentreAttendance.stats.overallPercent")}</div>
          </div>
          <div data-dflt-card="" className="rounded-lg border border-neutral-200 bg-white p-3 text-center corp:flex dflt:flex corp:flex-col-reverse dflt:flex-col-reverse corp:justify-end dflt:justify-end corp:gap-1 dflt:gap-1 corp:rounded-xl corp:p-4 dflt:p-4 corp:text-start dflt:text-start corp:shadow-xs">
            {isLoading ? (
              <div className="mx-auto h-8 w-12 animate-pulse rounded bg-neutral-100 corp:mx-0 dflt:mx-0" />
            ) : (
              <div className="flex items-center justify-center gap-1 text-2xl font-bold tabular-nums text-neutral-800 corp:justify-start dflt:justify-start corp:font-semibold corp:text-foreground dflt:text-foreground">
                <Fire
                  size={22}
                  weight="fill"
                  aria-hidden="true"
                  className={cn(
                    attendanceStats?.currentStreak
                      ? "text-warning-500 [.ui-play_&]:text-play-warn"
                      : "text-neutral-300",
                  )}
                />
                {attendanceStats?.currentStreak ?? 0}
              </div>
            )}
            <div className="mt-1 text-xs text-neutral-500 corp:mt-0 dflt:mt-0 corp:text-sm corp:text-muted-foreground dflt:text-muted-foreground">{t("learningCentreAttendance.stats.dayStreak")}</div>
          </div>
          <div data-dflt-card="" className="rounded-lg border border-neutral-200 bg-white p-3 text-center corp:flex dflt:flex corp:flex-col-reverse dflt:flex-col-reverse corp:justify-end dflt:justify-end corp:gap-1 dflt:gap-1 corp:rounded-xl corp:p-4 dflt:p-4 corp:text-start dflt:text-start corp:shadow-xs">
            {isLoading ? (
              <div className="mx-auto h-8 w-12 animate-pulse rounded bg-neutral-100 corp:mx-0 dflt:mx-0" />
            ) : (
              <div className="text-2xl font-bold tabular-nums text-success-600 corp:font-semibold corp:text-foreground dflt:text-foreground">
                {attendanceStats?.presentDays ?? 0}
              </div>
            )}
            <div className="mt-1 text-xs text-neutral-500 corp:mt-0 dflt:mt-0 corp:text-sm corp:text-muted-foreground dflt:text-muted-foreground">{t("learningCentreAttendance.stats.daysPresent")}</div>
          </div>
          <div data-dflt-card="" className="rounded-lg border border-neutral-200 bg-white p-3 text-center corp:flex dflt:flex corp:flex-col-reverse dflt:flex-col-reverse corp:justify-end dflt:justify-end corp:gap-1 dflt:gap-1 corp:rounded-xl corp:p-4 dflt:p-4 corp:text-start dflt:text-start corp:shadow-xs">
            {isLoading ? (
              <div className="mx-auto h-8 w-12 animate-pulse rounded bg-neutral-100 corp:mx-0 dflt:mx-0" />
            ) : (
              <div className="text-2xl font-bold tabular-nums text-danger-500 corp:font-semibold">
                {attendanceStats?.absentDays ?? 0}
              </div>
            )}
            <div className="mt-1 text-xs text-neutral-500 corp:mt-0 dflt:mt-0 corp:text-sm corp:text-muted-foreground dflt:text-muted-foreground">{t("learningCentreAttendance.stats.daysAbsent")}</div>
          </div>
        </div>

        {/* Filters card */}
        <div data-dflt-card="" className="rounded-lg border border-neutral-200 bg-white p-4 corp:rounded-xl corp:shadow-xs">
          <div className="grid grid-cols-1 gap-stack md:grid-cols-2">
            {/* Date Range */}
            <RangeDateFilter range={dateRange} onChange={setDateRange} />

            {/* Batch */}
            <BatchDropdown
              label={getTerminology(ContentTerms.Batch, SystemTerms.Batch)}
              value={selectedBatchLabel}
              isAllSelected={selectedBatchId === null}
              options={batchOptions}
              onSelect={(batchId) => setSelectedBatchId(batchId)}
            />
          </div>

          {/* Clear Filters button */}
          {(dateRange.from || dateRange.to || selectedBatchId !== null) && (
            <div className="mt-4 text-end corp:mt-3 dflt:mt-3">
              <button
                onClick={clearFilters}
                className="inline-flex items-center rounded-md bg-neutral-100 px-3 py-2 text-sm font-medium text-neutral-700 hover:bg-neutral-200 corp:bg-transparent dflt:bg-transparent corp:p-0 dflt:p-0 corp:text-primary dflt:text-primary corp:hover:bg-transparent dflt:hover:bg-transparent corp:hover:underline dflt:hover:underline"
              >
                {t("learningCentreAttendance.filters.clear")}
              </button>
            </div>
          )}
        </div>

        {/* Mobile cards (visible on small screens) */}
        <div className="md:hidden">
          {isLoading ? (
            <LoadingState variant="list" count={4} />
          ) : error ? (
            <ErrorState
              variant="inline"
              message={(error as Error)?.message || t("learningCentreAttendance.error")}
            />
          ) : !isNullOrEmptyOrUndefined(paginatedData) ? (
            <div className="space-y-3">
              {paginatedData?.map((cls, idx) => (
                <div
                  key={idx}
                  data-dflt-card="" className="rounded-lg border border-neutral-200 bg-white p-3 space-y-2 corp:rounded-xl corp:p-4 dflt:p-4 corp:shadow-xs"
                >
                  <div className="text-sm font-semibold text-neutral-800">
                    {cls.sessionTitle}
                  </div>
                  <div className="text-xs text-neutral-600">
                    {formatDate(cls.meetingDate)}
                  </div>
                  <div className="flex flex-wrap gap-2">
                    <span
                      className={cn(
                        "rounded-full px-2 py-0.5 text-caption font-medium corp:bg-muted dflt:bg-muted corp:text-muted-foreground dflt:text-muted-foreground",
                        cls.accessLevel === "private"
                          ? "bg-primary-50 text-primary-600"
                          : "bg-info-50 text-info-600",
                      )}
                    >
                      {cls.accessLevel === "private"
                        ? t("learningCentreAttendance.accessLevel.private")
                        : t("learningCentreAttendance.accessLevel.public")}
                    </span>
                    <span
                      className={cn(
                        "rounded-full px-3 py-0.5 text-caption font-medium corp:inline-block dflt:inline-block corp:px-2.5 dflt:px-2.5 corp:lowercase dflt:lowercase corp:first-letter:uppercase dflt:first-letter:uppercase",
                        cls.attendanceStatus === "PRESENT"
                          ? "bg-success-50 text-success-600"
                          : cls.attendanceStatus === "ABSENT"
                            ? "bg-danger-100 text-danger-600"
                            : "bg-neutral-100 text-neutral-500",
                      )}
                    >
                      {cls.attendanceStatus === "UNMARKED"
                        ? t("learningCentreAttendance.status.unmarked")
                        : cls.attendanceStatus}
                    </span>
                  </div>
                </div>
              ))}
            </div>
          ) : (
            <EmptyState
              compact
              icon={CalendarX}
              title={t("learningCentreAttendance.empty.title", { liveClasses })}
              description={t("learningCentreAttendance.empty.description", { liveClasses })}
              action={{ label: t("learningCentreAttendance.empty.clearFilters"), onClick: clearFilters }}
              // dflt-card: one of the default look's floating cards (the class,
              // as EmptyState takes classes and not attributes).
              className="dflt-card rounded-lg border border-neutral-200 bg-white"
            />
          )}
        </div>

        {/* Table (visible on md and larger) */}
        <div data-dflt-card="" className="hidden overflow-hidden rounded-lg border border-neutral-200 md:block corp:rounded-xl corp:border-border corp:bg-card dflt:bg-card corp:shadow-xs">
          <div className="w-full overflow-x-auto">
            <table className="w-full min-w-table-wide table-auto border-collapse">
              <thead>
                <tr className="border-b border-neutral-200 bg-primary-100 text-start text-sm font-medium text-neutral-600 corp:border-border dflt:border-border corp:bg-muted dflt:bg-muted corp:text-xs corp:text-muted-foreground dflt:text-muted-foreground corp:[&>th]:text-start dflt:[&>th]:text-start corp:[&>th]:font-medium dflt:[&>th]:font-medium corp:[&>th]:py-2.5 dflt:[&>th]:py-2.5">
                  {/* <th className="w-10 px-4 py-3">
                    <Checkbox
                      checked={allRowsSelected}
                      onCheckedChange={(val) => toggleSelectAll(!!val)}
                      className="border-neutral-400 bg-white text-neutral-600 data-[state=checked]:bg-primary-500 data-[state=checked]:text-white"
                    />
                  </th> */}
                  {/* Batch column removed: the attendance API does not return a
                      per-row batch, and printing the filter label here showed
                      false data for every row. */}
                  <th className="px-4 py-3">{t("learningCentreAttendance.table.liveClassTitle", { liveClass })}</th>
                  <th className="px-4 py-3">{t("learningCentreAttendance.table.dateTime")}</th>
                  <th className="px-4 py-3">{t("learningCentreAttendance.table.classType", { liveClass })}</th>
                  <th className="px-4 py-3">{t("learningCentreAttendance.table.attendance")}</th>
                </tr>
              </thead>
              <tbody>
                {isLoading ? (
                  <tr>
                    <td colSpan={4} className="p-4">
                      <LoadingState variant="list" count={3} />
                    </td>
                  </tr>
                ) : error ? (
                  <tr>
                    <td colSpan={4} className="p-4">
                      <ErrorState
                        variant="inline"
                        message={(error as Error)?.message || t("learningCentreAttendance.error")}
                      />
                    </td>
                  </tr>
                ) : !isNullOrEmptyOrUndefined(paginatedData) ? (
                  paginatedData?.map((cls, idx) => (
                    <tr
                      key={idx}
                      className="border-b border-neutral-200 text-sm text-neutral-600 hover:bg-neutral-50 corp:border-border dflt:border-border corp:text-foreground dflt:text-foreground corp:last:border-b-0 dflt:last:border-b-0 corp:hover:bg-muted/50 dflt:hover:bg-muted/50"
                    >
                      {/* <td className="px-4 py-3">
                        <Checkbox
                          checked={!!rowSelections[idx]}
                          onCheckedChange={(val) => {
                            toggleRowSelection(idx, !!val);
                            console.log(rowSelections);
                          }}
                          className="flex size-4 items-center justify-center border-neutral-400 text-neutral-600 shadow-none data-[state=checked]:bg-primary-500 data-[state=checked]:text-white"
                        />
                      </td> */}
                      <td className="px-4 py-3">{cls.sessionTitle}</td>
                      <td className="px-4 py-3">
                        {formatDate(cls.meetingDate)}
                      </td>
                      <td className="px-4 py-3">
                        <span
                          className={cn(
                            "rounded-full px-2 py-0.5 text-xs font-medium corp:bg-muted dflt:bg-muted corp:text-muted-foreground dflt:text-muted-foreground",
                            cls.accessLevel === "private"
                              ? "bg-primary-50 text-primary-600"
                              : "bg-info-50 text-info-600",
                          )}
                        >
                          {cls.accessLevel === "private"
                            ? t("learningCentreAttendance.accessLevel.private")
                            : t("learningCentreAttendance.accessLevel.public")}
                        </span>
                      </td>
                      <td className="px-4 py-3">
                        <span
                          className={cn(
                            "rounded-full px-3 py-0.5 text-xs font-medium corp:inline-block dflt:inline-block corp:px-2.5 dflt:px-2.5 corp:lowercase dflt:lowercase corp:first-letter:uppercase dflt:first-letter:uppercase",
                            cls.attendanceStatus === "PRESENT"
                              ? "bg-success-50 text-success-600"
                              : cls.attendanceStatus === "ABSENT"
                                ? "bg-danger-100 text-danger-600"
                                : "bg-neutral-100 text-neutral-500",
                          )}
                        >
                          {cls.attendanceStatus === "UNMARKED"
                            ? t("learningCentreAttendance.status.unmarked")
                            : cls.attendanceStatus}
                        </span>
                      </td>
                    </tr>
                  ))
                ) : (
                  <tr>
                    <td colSpan={4} className="p-4">
                      <EmptyState
                        compact
                        icon={CalendarX}
                        title={t("learningCentreAttendance.empty.title", { liveClasses })}
                        description={t("learningCentreAttendance.empty.description", { liveClasses })}
                        action={{ label: t("learningCentreAttendance.empty.clearFilters"), onClick: clearFilters }}
                      />
                    </td>
                  </tr>
                )}
              </tbody>
            </table>
          </div>
        </div>

        {/* Pagination controls */}
        <div className="mt-4 flex justify-center md:justify-end">
          <MyPagination
            currentPage={page}
            totalPages={totalPages}
            onPageChange={setPage}
          />
        </div>
      </div>
    </LayoutContainer>
  );
}

interface RangeDateFilterProps {
  range: { from?: Date; to?: Date };
  onChange: (r: { from?: Date; to?: Date }) => void;
}

function RangeDateFilter({ range, onChange }: RangeDateFilterProps) {
  const { t } = useTranslation("miscRoutesB");
  const { from, to } = range;
  const presets = [
    { label: t("learningCentreAttendance.filters.dateRange.pastDay"), from: startOfDay(subDays(new Date(), 1)) },
    {
      label: t("learningCentreAttendance.filters.dateRange.pastWeek"),
      from: startOfDay(subDays(new Date(), 7)),
    },
    {
      label: t("learningCentreAttendance.filters.dateRange.pastMonth"),
      from: startOfDay(subMonths(new Date(), 1)),
    },
    {
      label: t("learningCentreAttendance.filters.dateRange.pastSixMonths"),
      from: startOfDay(subMonths(new Date(), 6)),
    },
    {
      label: t("learningCentreAttendance.filters.dateRange.pastYear"),
      from: startOfDay(subYears(new Date(), 1)),
    },
  ];
  return (
    <div className="w-full">
      <Popover>
        <PopoverTrigger asChild>
          <button
            type="button"
            className={cn(
              "flex h-11 w-full items-center justify-between rounded-md border border-neutral-300 bg-white px-3 py-2 text-sm",
              from || to ? "text-neutral-900" : "text-neutral-500",
              "focus-visible:border-primary-500 focus-visible:outline-none focus-visible:ring-1 focus-visible:ring-primary-500",
            )}
          >
            {from && to ? (
              t("learningCentreAttendance.filters.dateRange.range", {
                from: formatDate(from),
                to: formatDate(to),
              })
            ) : from ? (
              t("learningCentreAttendance.filters.dateRange.from", { date: formatDate(from) })
            ) : (
              t("learningCentreAttendance.filters.dateRange.placeholder")
            )}
            <CalendarBlank className="ms-2 size-4 text-neutral-500" />
          </button>
        </PopoverTrigger>
        <PopoverContent className="w-dialog-lg p-3 sm:w-auto" align="start">
          <div className="flex flex-col gap-stack sm:flex-row">
            <Calendar
              mode="range"
              selected={range}
              onSelect={(sel: { from?: Date; to?: Date } | undefined) =>
                onChange(sel || {})
              }
              className="sm:border-e sm:border-neutral-100 sm:pe-3"
            />
            {/* Quick presets */}
            <div className="flex flex-col gap-2 pt-1">
              <h4 className="mb-1 text-xs font-medium text-neutral-500">
                {t("learningCentreAttendance.filters.dateRange.quickSelect")}
              </h4>
              {presets.map((preset) => (
                <button
                  key={preset.label}
                  onClick={() =>
                    onChange({ from: preset.from, to: new Date() })
                  }
                  className="w-full rounded-md border border-neutral-200 bg-white px-3 py-2 text-start text-xs hover:border-neutral-300 hover:bg-neutral-50"
                >
                  {preset.label}
                </button>
              ))}
            </div>
          </div>
        </PopoverContent>
      </Popover>
    </div>
  );
}

interface BatchDropdownProps {
  label: string;
  value: string;
  isAllSelected: boolean;
  options: Array<{ label: string; value: string | null }>;
  onSelect: (batchId: string | null) => void;
}

function BatchDropdown({
  label,
  value,
  isAllSelected,
  options,
  onSelect,
}: BatchDropdownProps) {
  return (
    <div className="w-full">
      <Popover>
        <PopoverTrigger asChild>
          <button
            type="button"
            className={cn(
              "flex h-11 w-full items-center justify-between rounded-md border border-neutral-300 bg-white px-3 py-2 text-sm",
              !isAllSelected
                ? "text-neutral-900"
                : "text-neutral-500",
              "focus-visible:border-primary-500 focus-visible:outline-none focus-visible:ring-1 focus-visible:ring-primary-500",
            )}
          >
            {value || label}
            <CaretDown className="ms-2 size-4 text-neutral-500" />
          </button>
        </PopoverTrigger>
        <PopoverContent className="w-dialog-sm p-3 sm:w-auto" align="start">
          <div className="flex max-h-screen-50 flex-col gap-2 overflow-auto">
            <h4 className="mb-1 text-xs font-medium text-neutral-500">
              {label}
            </h4>
            {options.map((opt) => (
              <button
                key={opt.value || "all"}
                onClick={() => onSelect(opt.value)}
                className={`w-full rounded-md border border-neutral-200 bg-white px-3 py-2 text-start text-xs hover:border-neutral-300 hover:bg-neutral-50 ${
                  value === opt.label ? "bg-primary-50 text-primary-600" : ""
                }`}
              >
                {opt.label}
              </button>
            ))}
          </div>
        </PopoverContent>
      </Popover>
    </div>
  );
}
