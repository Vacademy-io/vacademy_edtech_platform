import { useCallback, useEffect, useRef, useState } from "react";
import { useQueryClient } from "@tanstack/react-query";
import { Preferences } from "@capacitor/preferences";
import { fetchPaymentLog, payInstallments } from "./fees-api";
import {
  parsePendingPayments,
  paymentOutcome,
  readRazorpayOrder,
  type PendingPayment,
  type RazorpayOrder,
} from "./fees-model";
import { FEES_QUERY_ROOT } from "./use-fees";

/**
 * Where an online payment for one fee plan stands.
 *   starting   → asking the server for an order
 *   checkout   → the gateway's window is open
 *   confirming → the gateway took the payment; waiting for the server to record it
 *   paid / failed / pending / cancelled → told to the learner in plain words
 */
export type PayPhase =
  | { phase: "idle" }
  | { phase: "starting" }
  | { phase: "checkout"; paymentLogId: string }
  | { phase: "confirming"; paymentLogId: string }
  | { phase: "paid"; amount: number }
  | { phase: "pending"; paymentLogId: string }
  | { phase: "failed"; reason: "start" | "declined" | "gateway" }
  | { phase: "cancelled" };

const PENDING_KEY = "vacademy:fees:pending-payments";
const POLL_MS = 2500;
const POLL_TRIES = 14;
const RECHECK_TRIES = 4;

const readPending = (): PendingPayment[] => {
  try {
    return parsePendingPayments(sessionStorage.getItem(PENDING_KEY), Date.now());
  } catch {
    return [];
  }
};
const writePending = (list: PendingPayment[]) => {
  try {
    if (list.length) sessionStorage.setItem(PENDING_KEY, JSON.stringify(list));
    else sessionStorage.removeItem(PENDING_KEY);
  } catch {
    // Private mode: the payment still completes, it just is not remembered across a reload.
  }
};
const forgetPending = (paymentLogId: string) =>
  writePending(readPending().filter((p) => p.paymentLogId !== paymentLogId));

async function learnerContact(): Promise<{ email: string; contact: string; name: string }> {
  try {
    const { value } = await Preferences.get({ key: "StudentDetails" });
    const d = value ? (JSON.parse(value) as Record<string, unknown>) : {};
    const s = (v: unknown) => (typeof v === "string" ? v.trim() : "");
    return {
      email: s(d.email) || s(d.parents_email),
      contact: s(d.mobile_number) || s(d.parents_mobile_number),
      name: s(d.full_name),
    };
  } catch {
    return { email: "", contact: "", name: "" };
  }
}

interface Options {
  planId: string;
  instituteId: string | undefined;
  /** Opens the gateway window for an order the server created. */
  openCheckout: (order: RazorpayOrder, contact: { email: string; contact: string }) => void;
}

/**
 * Pays some installments of one plan online. One payment at a time: a second
 * press while one is in flight does nothing, and a payment the gateway took but
 * the server has not recorded yet keeps the plan locked (also across a reload)
 * until it is confirmed, fails, or half an hour passes.
 */
export function usePayInstallments({ planId, instituteId, openCheckout }: Options) {
  const queryClient = useQueryClient();
  const [state, setState] = useState<PayPhase>({ phase: "idle" });
  const stateRef = useRef(state);
  stateRef.current = state;
  const busy = useRef(false);
  const alive = useRef(true);
  const amountRef = useRef(0);
  useEffect(() => {
    alive.current = true;
    return () => {
      alive.current = false;
    };
  }, []);
  const set = useCallback((next: PayPhase) => {
    if (alive.current) setState(next);
  }, []);

  const refresh = useCallback(() => {
    void queryClient.invalidateQueries({ queryKey: [FEES_QUERY_ROOT] });
    // The payment is marked paid a moment before it is put against the installments.
    window.setTimeout(() => {
      if (alive.current) void queryClient.invalidateQueries({ queryKey: [FEES_QUERY_ROOT] });
    }, 3000);
  }, [queryClient]);

  /** Asks the server about a payment until it is settled one way or the other, or we stop waiting. */
  const confirm = useCallback(
    async (paymentLogId: string, tries: number) => {
      set({ phase: "confirming", paymentLogId });
      for (let i = 0; i < tries; i += 1) {
        let outcome: ReturnType<typeof paymentOutcome> = "pending";
        try {
          outcome = paymentOutcome(await fetchPaymentLog(paymentLogId));
        } catch {
          // A failed check is not a failed payment: keep waiting.
        }
        if (!alive.current) return;
        if (outcome === "paid") {
          forgetPending(paymentLogId);
          busy.current = false;
          set({ phase: "paid", amount: amountRef.current });
          refresh();
          return;
        }
        if (outcome === "failed") {
          forgetPending(paymentLogId);
          busy.current = false;
          set({ phase: "failed", reason: "declined" });
          refresh();
          return;
        }
        await new Promise((resolve) => window.setTimeout(resolve, POLL_MS));
        if (!alive.current) return;
      }
      busy.current = false;
      set({ phase: "pending", paymentLogId });
    },
    [refresh, set]
  );

  // A payment left unconfirmed by an earlier visit (reload, app switch): pick it up.
  useEffect(() => {
    const pending = readPending().find((p) => p.planId === planId);
    if (!pending || busy.current) return;
    busy.current = true;
    amountRef.current = pending.amount;
    void confirm(pending.paymentLogId, RECHECK_TRIES);
  }, [planId, confirm]);

  const start = useCallback(
    async (installmentIds: string[], amount: number, currency: string) => {
      if (busy.current || !instituteId || !installmentIds.length) return;
      if (readPending().some((p) => p.planId === planId)) return;
      busy.current = true;
      amountRef.current = amount;
      set({ phase: "starting" });
      try {
        const who = await learnerContact();
        const order = readRazorpayOrder(
          await payInstallments({ instituteId, installmentIds, email: who.email, contact: who.contact })
        );
        if (!order) throw new Error("not a payable order");
        if (!alive.current) return;
        orderRef.current = { paymentLogId: order.paymentLogId, amount, currency };
        set({ phase: "checkout", paymentLogId: order.paymentLogId });
        openCheckout(order, who);
      } catch (error) {
        console.error("[Fees] could not start the payment", error);
        busy.current = false;
        set({ phase: "failed", reason: "start" });
      }
    },
    [instituteId, planId, openCheckout, set]
  );
  const orderRef = useRef<{ paymentLogId: string; amount: number; currency: string } | null>(null);

  /** The gateway says the learner paid. Remember it, then wait for the server to record it. */
  const onGatewayPaid = useCallback(() => {
    const order = orderRef.current;
    if (!order) return;
    writePending([
      ...readPending().filter((p) => p.planId !== planId),
      { planId, paymentLogId: order.paymentLogId, amount: order.amount, currency: order.currency, at: Date.now() },
    ]);
    void confirm(order.paymentLogId, POLL_TRIES);
  }, [planId, confirm]);

  /** The gateway window closed without a payment, or could not open. */
  const onGatewayClosed = useCallback(async () => {
    const current = stateRef.current;
    if (current.phase === "starting") {
      busy.current = false;
      set({ phase: "failed", reason: "gateway" });
      return;
    }
    if (current.phase !== "checkout") return;
    // One look at the server: a card that was declined before the window was closed is a failure, not a change of mind.
    let outcome: ReturnType<typeof paymentOutcome> = "pending";
    try {
      outcome = paymentOutcome(await fetchPaymentLog(current.paymentLogId));
    } catch {
      // Unknown: treat as closed without paying.
    }
    if (!alive.current || stateRef.current.phase !== "checkout") return;
    if (outcome === "paid") {
      onGatewayPaid();
      return;
    }
    busy.current = false;
    set(outcome === "failed" ? { phase: "failed", reason: "declined" } : { phase: "cancelled" });
  }, [onGatewayPaid, set]);

  /** "Check again" on a payment still being confirmed. Safe to press any number of times. */
  const checkAgain = useCallback(() => {
    const current = stateRef.current;
    if (current.phase !== "pending" || busy.current) return;
    busy.current = true;
    void confirm(current.paymentLogId, RECHECK_TRIES);
  }, [confirm]);

  const dismiss = useCallback(() => {
    const current = stateRef.current.phase;
    if (current === "paid" || current === "failed" || current === "cancelled") set({ phase: "idle" });
  }, [set]);

  const inFlight = state.phase === "starting" || state.phase === "checkout" || state.phase === "confirming";
  return { state, inFlight, locked: inFlight || state.phase === "pending", start, onGatewayPaid, onGatewayClosed, checkAgain, dismiss };
}
