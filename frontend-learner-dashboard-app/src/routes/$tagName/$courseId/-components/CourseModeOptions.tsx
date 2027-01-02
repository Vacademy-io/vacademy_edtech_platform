import React, { useEffect, useRef, useState } from "react";
import { useTranslation } from "react-i18next";
import { ChalkboardTeacher, GraduationCap, Laptop } from "@phosphor-icons/react";
import { RadioGroup, RadioGroupItem } from "@/components/ui/radio-group";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { cn } from "@/lib/utils";
import { fetchCpoSchedule } from "@/components/common/enroll-by-invite/-services/enroll-invite-services";
import { isInviteAvailable } from "@/lib/invite-availability";
import { formatAmountLabel } from "../../-components/components/catalog/catalog-format";
import {
  getOpenEnrollInvite,
  invitePaymentEntryFor,
  type CourseLevel,
} from "../../-services/course-levels-service";
import { resolveVersionOffer } from "../-utils/course-version-selection";
import { formatDueDate, installmentPlanOf, type InstallmentPlan } from "../../-utils/course-modes";

/** What a button buys: one batch, through one invite. */
export interface ModePurchase {
  packageSessionId: string;
  enrollInviteId: string;
  price: number;
}

interface ModeOffer {
  loading: boolean;
  /** Null when the price could not be read: the card then offers nothing. */
  /** `feePlan`: the batch's own invite is paid in instalments, so there is no pay-in-full. */
  full: { price: number; mrp?: number; currency?: string; open: boolean; feePlan: boolean } | null;
  installments: (InstallmentPlan & { inviteId: string }) | null;
}

const loadInstallments = async (
  instituteId: string,
  packageSessionId: string,
  inviteId: string,
): Promise<ModeOffer["installments"]> => {
  const invite = await getOpenEnrollInvite(instituteId, inviteId);
  if (!isInviteAvailable(invite.availability_status)) return null;
  const entry = invitePaymentEntryFor(invite, packageSessionId);
  const optionId = (entry?.payment_option as { id?: string } | undefined)?.id;
  if (!optionId || entry?.package_session_id !== packageSessionId) return null;
  const plan = installmentPlanOf(await fetchCpoSchedule(optionId));
  return plan ? { ...plan, inviteId } : null;
};

/** Every mode's prices at once: the switch shows all of them side by side. */
const useModeOffers = (
  instituteId: string,
  versions: CourseLevel[],
  installmentInvites?: Record<string, string>,
): ModeOffer[] => {
  const [offers, setOffers] = useState<Record<string, ModeOffer>>({});
  // `versions` is rebuilt on every render; batches and invites identify it.
  const key = versions
    .map((v) => `${v.packageSessionId}|${v.enrollInviteId}|${installmentInvites?.[v.packageSessionId] ?? ""}`)
    .join(",");

  useEffect(() => {
    let alive = true;
    setOffers({});
    versions.forEach((version) => {
      const { packageSessionId, enrollInviteId } = version;
      if (!enrollInviteId) return;
      const full = getOpenEnrollInvite(instituteId, enrollInviteId)
        .then((invite) => {
          const resolved = resolveVersionOffer(version, invite);
          const option = invitePaymentEntryFor(invite, packageSessionId)?.payment_option as { type?: string } | undefined;
          return {
            price: resolved.price,
            mrp: resolved.elevatedPrice ?? undefined,
            currency: resolved.currency ?? undefined,
            open: isInviteAvailable(resolved.availability),
            feePlan: String(option?.type).toUpperCase() === "CPO",
          };
        })
        .catch(() => null);
      full
        .then(async (f) => {
          const inviteId = f?.feePlan ? enrollInviteId : installmentInvites?.[packageSessionId];
          const installments = inviteId
            ? await loadInstallments(instituteId, packageSessionId, inviteId).catch(() => null)
            : null;
          return { loading: false, full: f, installments };
        })
        .then((offer) => {
          if (alive) setOffers((all) => ({ ...all, [packageSessionId]: offer }));
        });
    });
    return () => {
      alive = false;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [instituteId, key]);

  return versions.map((v) => offers[v.packageSessionId] ?? { loading: true, full: null, installments: null });
};

type PayChoice = "full" | "installments";

const modeIcon = (mode: string) =>
  /offline|classroom|cent(re|er)/i.test(mode) ? ChalkboardTeacher : /online/i.test(mode) ? Laptop : GraduationCap;

const TRIGGER =
  "flex h-auto min-w-0 flex-col gap-0.5 whitespace-normal rounded-lg border-2 border-transparent px-2 py-2 text-palette-muted data-[state=active]:border-palette-primary data-[state=active]:bg-white data-[state=active]:text-palette-text";
const OPTION = "flex cursor-pointer items-start gap-2.5 rounded-xl border-2 p-3 transition-colors";
const RADIO = "mt-0.5 shrink-0 border-palette-primary text-palette-primary [&_svg]:rounded-full [&_svg]:bg-current";
const BUY =
  "w-full rounded-xl bg-palette-primary px-4 py-3 text-sm font-bold text-white transition-opacity hover:opacity-90";

/** The chosen mode: how to pay, and the button. */
const ModePayment: React.FC<{
  version: CourseLevel;
  offer: ModeOffer;
  choice: PayChoice;
  onChoice: (choice: PayChoice) => void;
  locale?: string;
  onPurchase: (purchase: ModePurchase) => void;
}> = ({ version, offer, choice, onChoice, locale, onPurchase }) => {
  const { t } = useTranslation("coursePlayerB");
  const { loading, full, installments } = offer;
  const mode = (version.sessionName || "").trim();
  const money = (amount: number) => formatAmountLabel(amount, full?.currency, locale);

  if (loading) {
    return (
      <span role="status" className="block h-24 w-full animate-pulse rounded-xl bg-palette-sand">
        <span className="sr-only">{t("courseDetails.priceLoading", "Loading price")}</span>
      </span>
    );
  }
  if (!full) {
    return (
      <p className="text-sm text-palette-muted">
        {t("courseDetails.modes.unavailable", "Price is not available right now")}
      </p>
    );
  }

  // A fee-plan batch can only be paid in instalments, whatever was picked on the other mode.
  const partsOnly = full.feePlan && !!installments;
  const inParts = !!installments && (partsOnly || choice === "installments");
  const payNow = inParts ? (installments.parts[0]?.amount ?? 0) : full.price;
  const saving = installments ? installments.total - full.price : 0;
  const optionClass = (selected: boolean) =>
    cn(OPTION, selected ? "border-palette-primary bg-white" : "border-palette-border bg-white");
  const fullPrice = (
    <span className="flex flex-wrap items-baseline gap-2">
      <span className="text-2xl font-bold leading-8 text-palette-text">
        {full.price === 0 ? t("courseDetails.page.free", "Free") : money(full.price)}
      </span>
      {typeof full.mrp === "number" && full.mrp > full.price && (
        <s className="text-sm text-palette-muted">{money(full.mrp)}</s>
      )}
    </span>
  );
  const buy = () =>
    onPurchase({
      packageSessionId: version.packageSessionId,
      enrollInviteId: inParts ? installments.inviteId : (version.enrollInviteId as string),
      price: inParts ? installments.total : full.price,
    });

  return (
    <div className="flex flex-col gap-3">
      {!installments ? (
        fullPrice
      ) : (
        <RadioGroup
          value={inParts ? "installments" : "full"}
          onValueChange={(value) => onChoice(value as PayChoice)}
          className="gap-2"
        >
          {!partsOnly && (
          <label className={optionClass(!inParts)}>
            <RadioGroupItem value="full" className={RADIO} />
            <span className="flex min-w-0 flex-1 flex-col gap-0.5">
              <span className="flex flex-wrap items-center justify-between gap-2">
                <span className="text-sm font-bold text-palette-text">
                  {t("courseDetails.modes.payFull", "Pay in full")}
                </span>
                {saving > 0 && (
                  <span className="rounded-full bg-success-100 px-2 py-0.5 text-xs font-bold text-success-700">
                    {t("courseDetails.modes.save", { amount: money(saving), defaultValue: "Save {{amount}}" })}
                  </span>
                )}
              </span>
              {fullPrice}
            </span>
          </label>
          )}
          <label className={optionClass(inParts)}>
            <RadioGroupItem value="installments" className={RADIO} />
            <span className="flex min-w-0 flex-1 flex-col gap-1">
              <span className="flex flex-wrap items-baseline justify-between gap-2">
                <span className="text-sm font-bold text-palette-text">
                  {t("courseDetails.modes.installmentsOption", {
                    number: installments.parts.length,
                    defaultValue: "{{number}} installments",
                  })}
                </span>
                <span className="text-xs text-palette-muted">
                  {t("courseDetails.modes.total", { amount: money(installments.total), defaultValue: "{{amount}} total" })}
                </span>
              </span>
              <span className="flex flex-col gap-0.5 text-xs text-palette-muted">
                {installments.parts.map((part, index) => (
                  <span key={index} className="flex justify-between gap-3">
                    <span>
                      {index === 0
                        ? t("courseDetails.modes.payNow", "Pay now")
                        : part.dueDate
                          ? formatDueDate(part.dueDate, locale)
                          : t("courseDetails.modes.later", "Later")}
                    </span>
                    <span className="font-semibold text-palette-text">{money(part.amount)}</span>
                  </span>
                ))}
              </span>
            </span>
          </label>
        </RadioGroup>
      )}
      {!full.open ? (
        <p className="text-sm font-semibold text-palette-muted">
          {t("courseDetails.modes.closed", "Enrollment is closed")}
        </p>
      ) : (
        <button type="button" className={BUY} onClick={buy}>
          {t("courseDetails.modes.buy", { mode, defaultValue: "Buy {{mode}}" })}
          {payNow > 0 && ` · ${money(payNow)}`}
        </button>
      )}
    </div>
  );
};

/** The course's modes for the enrol card: a switch with each price, then how to pay. */
export const CourseModeOptions: React.FC<{
  id?: string;
  instituteId: string;
  versions: CourseLevel[];
  installmentInvites?: Record<string, string>;
  priceNote?: string;
  locale?: string;
  /** The batch the page is on (a link may name the Offline one): selected first. */
  initialPackageSessionId?: string;
  onPurchase: (purchase: ModePurchase) => void;
  /** Lets the page drop its own sticky "see fees" bar while the options are on screen. */
  onInViewChange?: (inView: boolean) => void;
}> = ({ id, instituteId, versions, installmentInvites, priceNote, locale, initialPackageSessionId, onPurchase, onInViewChange }) => {
  const { t } = useTranslation("coursePlayerB");
  const ref = useRef<HTMLDivElement>(null);
  const offers = useModeOffers(instituteId, versions, installmentInvites);
  const [picked, setPicked] = useState("");
  const [choice, setChoice] = useState<PayChoice>("full");
  const offered = (psId?: string) => versions.some((v) => v.packageSessionId === psId);
  const selected = offered(picked)
    ? picked
    : offered(initialPackageSessionId)
      ? (initialPackageSessionId as string)
      : (versions[0]?.packageSessionId ?? "");

  useEffect(() => {
    const element = ref.current;
    if (!element || !onInViewChange || typeof IntersectionObserver === "undefined") return;
    const observer = new IntersectionObserver((entries) => onInViewChange(!!entries[entries.length - 1]?.isIntersecting));
    observer.observe(element);
    return () => {
      observer.disconnect();
      onInViewChange(false);
    };
  }, [onInViewChange]);

  return (
    <div ref={ref} id={id} className="flex w-full scroll-mt-40 flex-col gap-3">
      <p className="text-sm font-bold text-palette-text">
        {t("courseDetails.modes.heading", "Choose how you want to study")}
      </p>
      <Tabs value={selected} onValueChange={setPicked}>
        <TabsList
          className={cn("grid h-auto w-full gap-1 bg-palette-sand p-1", versions.length > 2 ? "grid-cols-3" : "grid-cols-2")}
        >
          {versions.map((version, index) => {
            const mode = (version.sessionName || "").trim();
            const Icon = modeIcon(mode);
            const full = offers[index]?.full;
            return (
              <TabsTrigger key={version.packageSessionId} value={version.packageSessionId} className={TRIGGER}>
                <span className="flex items-center gap-1.5 text-sm font-bold">
                  <Icon size={16} weight="fill" aria-hidden />
                  {mode}
                </span>
                <span className="text-xs font-semibold">
                  {full
                    ? formatAmountLabel(
                        full.feePlan ? (offers[index]?.installments?.total ?? full.price) : full.price,
                        full.currency,
                        locale,
                      )
                    : "…"}
                </span>
              </TabsTrigger>
            );
          })}
        </TabsList>
        {versions.map((version, index) => (
          <TabsContent key={version.packageSessionId} value={version.packageSessionId} className="mt-3">
            <ModePayment
              version={version}
              offer={offers[index] as ModeOffer}
              choice={choice}
              onChoice={setChoice}
              locale={locale}
              onPurchase={onPurchase}
            />
          </TabsContent>
        ))}
      </Tabs>
      {priceNote && <p className="text-center text-xs leading-4 text-palette-muted">{priceNote}</p>}
    </div>
  );
};
