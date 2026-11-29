# SuchBliss — Registration, Trial & Payment Spec: Gap Analysis

**Institute:** SuchBliss (`54d0a67f-8a13-4137-872d-f62d68ef7971`) · **Live batch:** `66b6da76-2958-4581-81f1-2d3babe98dd5` · **Holding batch:** `6b7960a6` (INVITED)
**Reviewed:** 2026-11-27 against the client spec *Registration, Trial, Payment & Member Dashboard*
**Companion:** [SUCHBLISS_AUTOMATION.md](SUCHBLISS_AUTOMATION.md) (runbook; stale since 2026-08-12)

Every figure below was measured against production on 2026-11-27, not inferred. Where a
claim could not be verified it says so.

---

## 0. Summary

| # | Spec requirement | State | Severity |
|---|---|---|---|
| 1 | One trial per learner, consumed only by a successful payment | **Broken both ways** | Revenue + trust |
| 2 | Three invites misconfigured | **Broken** | Revenue |
| 3 | Class access tied to valid payment | **Broken** | Revenue |
| 4 | Active member must not re-register | **Not enforced** | Duplicate charges |
| 5 | AutoPay created *and verified* | **Not verified** | Silent churn |
| 6 | Two-day grace, then access stops | **Half-wired** | Access leak |
| 7 | Pre-charge reminder without a stop link | **Violated** | Churn |
| 8 | No duplicate reminders | **Violated** | Trust |
| 9 | One user, one account | **Violated** | Eligibility |
| 10 | Idempotent payments/memberships | **Broken** | Ledger integrity |
| 11 | Audit trail | **Missing for cancellations** | Support |

Section 12 records what was changed on 2026-11-27 and what each change was measured to do.

---

## 1. Trial eligibility is wrong in both directions

**Spec:** consumed if and only if a successful trial payment exists. A failed or incomplete
payment must not consume it.

**Implementation** (`UserPlanRepository.hasConsumedTrialByPhone`, and the
`hasConsumedTrialAtInstitute` twin):

```
is_trial = true
AND end_date < now
AND (a mapping exists OR a PAID payment_log exists)
```

Two gates call it. `EnrollmentFormService.trialAvailableFor` decides what the form offers
(cosmetic, passes an empty currentPlanId). `UserPlanService.hasConsumedTrial` is the one
that decides the money: when it returns true, `trialDays` is forced to 0, so no trial
window is created, `is_trial` stays false, and `SubscriptionPaymentOptionOperation` charges
the plan price instead of the small mandate-authorisation amount.

**Defect A — the mapping arm.** An abandoned checkout leaves a mapping in the INVITED
holding batch, which satisfies `a mapping exists` and burns the trial. **19 phone numbers
are wrongly blocked**, among them Anshu Arora, Dinesh, Manshi jaiswar, Perminder, Priyanka
Sinha, Ramssh, Sweccha Verma, Umesh, vandana pandey, Vandana Pardasaney and Vandana singh.
Each would be refused the trial and quoted the full price. This is what happened to Ratula
Vig on 2026-11-20 and it is not a one-off.

**Defect B — the end_date clause.** Eligibility is not consumed until the trial *ends*, so a
learner who pays today is still eligible today and can take a second trial on another
invite (there are 8 live). Richa Arora sits in that window right now.

**Underneath:** there is no stored `trial_used`. Eligibility is re-derived on every check
from plan rows, keyed on `is_trial` — the same column that drifts across duplicate rows.
Spec section 8 asks for `trial_used`, `trial_payment_status` and `trial_payment_date` as
stored facts; none exist.

### Fix, measured

```
is_trial = true
AND a PAID payment_log exists
```

Dropping the mapping arm and the end_date clause. Effect across the 76 SuchBliss phone
numbers:

| outcome | numbers |
|---|---|
| unchanged, already consumed | 43 |
| unchanged, still available | 13 |
| regain a trial that was wrongly burned | **19** |
| newly blocked, closing defect B | **1** (Richa Arora) |

Enforcement is kept for 54 learners who hold a PAID payment on a trial plan. Of the 59 such
payments, 57 are the small trial charge; the two larger ones are Ratula (remediated by hand)
and a historical Vibhuti row. Keying on the flag plus a PAID log is therefore more robust
than matching the amount.

The end_date clause was originally added because a retrying learner creates several trial
rows minutes apart. That reasoning only applies to the mapping arm: a retry row has no PAID
log, so requiring one makes the date test unnecessary.

---

## 2. Three invites are half-configured and still live

`UserPlanService.applyAutopayFromInviteSetting` reads `AUTOPAY_SETTING` from each invite's
`setting_json`. If `ENABLED` is absent it short-circuits: **no trial window and no autopay
mandate**.

| invite | ENABLED | TRIAL_DAYS | plans |
|---|---|---|---|
| `xbat86`, `ey582o`, `yuk4fg`, `55n21f`, `zqkloy` | true | 14 | 178 |
| `3da9sr` | **absent** | **absent** | 2 |
| `0yoz9t` | **AUTOPAY_SETTING absent** | — | 2 |
| `fqmn0c` | **absent** | **absent** | 0 |

All four plans on the two used invites are broken:

```
0yoz9t  Jack Root     ACTIVE, never paid, 1-year plan Jul 2026 -> Jul 2027, no autopay
0yoz9t  Neeraj        ACTIVE, never paid, 1-year plan, no autopay
3da9sr  Reema Garg    PENDING_FOR_PAYMENT, no end_date, stuck
3da9sr  Vandana Singh PENDING_FOR_PAYMENT, no end_date, stuck
```

Both invites are still ACTIVE, so anyone handed those links today gets the same outcome.
This also explains two anomalies listed separately below: Jack Root and Neeraj are the only
active paid members with zero mandates, and they hold access with no payment.

The same three invites carry **no PAYMENT_SUCCESS trigger** on `suchbliss_welcome_wa_wf`,
so learners entering there receive no welcome message either.

This breaks the spec requirement that the trial rule apply identically across all entry
points — today the offer depends on which link the learner was sent.

---

## 3. Access granted without payment

Spec 9.10. Nine learners hold an ACTIVE mapping with zero PAID payment logs:

| learner | plan status | note |
|---|---|---|
| Jack Root, Neeraj | ACTIVE | never paid (see section 2) |
| Anshu Arora, Perminder, Piyush Srivastava, Ujjesha, Umesh | PENDING_FOR_PAYMENT | abandoned checkout |
| Anushree Mishra, Nitika Maheshwari | PAYMENT_FAILED | failed charge, access kept |

Piyush Srivastava is on the live class roster receiving daily links.

---

## 4. Nothing stops an active member re-registering

Spec 4C requires an active paid member to be routed to the dashboard, never offered
registration. **14 open checkout plans exist across 8 active members** — Ratula 4, Nitika 3,
Priyanka 3, plus Jyoti Diwan, Vandana singh, Vibhuti, test manshu. Each is independently
completable, which would charge them again and create a second membership.

---

## 5. AutoPay is never verified and failure is silent

Spec 2.5 and 9.4: create *and verify* the mandate; do not assume initiating means active.

- There is no verification step after signup.
- `RenewalChargeService` **skips silently** without an ACTIVE mandate — no charge, no
  message, no error row.
- **Jack Root and Neeraj hold ACTIVE paid plans with 0 mandates.** Their renewals will never
  fire and nothing will report it.
- **9 ACTIVE members have `auto_renewal_enabled = false` and `next_charge_at = null`**:
  Attika Jain, Manasvii Dutta, Nupur Sood, pallavi bedi, Ruchi Dhir, Shumaila faizi,
  Vandana singh, Jack Root, Neeraj. They lapse with no charge attempted. This is why
  Manasvii Dutta received *we could not renew your membership*.
- Sweccha Verma is inconsistent: autopay false but `next_charge_at = 2026-10-22` (past).

**How they get there** — checked per learner on 2026-11-27, not inferred. For pallavi bedi,
Shumaila faizi, Ruchi Dhir and Sweccha Verma the per-plan mandate reads **REVOKED**: they
cancelled autopay. `SubscriptionService.cancelSubscription` sets the plan CANCELED, turns
autopay off and revokes the mandate — correct. What follows is not: a later successful
payment runs `RenewalPaymentService.handleSuccessfulRenewal`, which sets the plan back to
**ACTIVE**, extends `end_date`, and at line 416 writes
`next_charge_at = autopayOn ? newEndDate : null`. With autopay off that is null, so the plan
leaves the charge sweep for good while still reading ACTIVE.

pallavi bedi and Shumaila faizi show the shape exactly: ₹1 on 13/10 Sep, ₹1,200 on 25 Sep,
₹1,200 on 26 Oct, then nothing on 26 Nov. Both plans ended 26 Nov 18:30 with
`renewal_attempt_count = 0` — not a failed charge, no charge at all.

The comment at that line names the intended compensating control: *the pre-expiry workflow
sends them the payment link each cycle instead of the sweep attempting a charge against a
dead mandate.* That part works. What was missing is the other half — nothing ends the
membership when the manual payment never comes. See section 6.

Spec 9.5 (one active mandate) **is** satisfied: no learner holds duplicates.

Mandates live in `user_institute_payment_gateway_mapping` joined via
`institute_payment_gateway_mapping` (SuchBliss: `df271ad1`, RAZORPAY). They are **not** in
`user_plan.json_payment_details`, which is null on every plan.

---

## 6. The two-day grace period is built, configured, and reachable by only half the plans

**Correction to an earlier draft of this document, which said the grace period did not
exist. It does, in both code and config.** `RenewalGracePolicy` implements it, anchored on
`end_date` in the invite billing timezone, and **all eight SuchBliss invites now carry
`AUTOPAY_SETTING.GRACE_PERIOD_DAYS = 2`**. `autopayChargeSchedulerEnabled` is true for the
institute, so the sweep that enforces it does run.

The defect is narrower and worse than a missing feature: **the deadline is only ever
evaluated inside the autopay charge sweep**, and that sweep selects armed plans only —

```
findDueForRenewalForInstitutes:  status = ACTIVE
                                 AND auto_renewal_enabled = true
                                 AND next_charge_at IS NOT NULL
```

A plan that falls out of that set is never charged **and never expired**. Status stays
ACTIVE, the mappings stay ACTIVE, the dashboard keeps showing a paying member, and class
access outlives the paid term with no end. Section 5 shows how plans land there.

Measured on 2026-11-27, SuchBliss had **6 ACTIVE plans already past their term with no
charge armed**, every one of them outside the sweep:

```
pallavi bedi     term ended 2026-11-26   autopay off, next_charge_at null, 3 payments
Shumaila faizi   term ended 2026-11-26   autopay off, next_charge_at null, 3 payments
Ruchi Dhir       term ended 2026-11-21   autopay off, next_charge_at null, 2 payments
Manasvii Dutta   term ended 2026-11-20   autopay off, next_charge_at null, 3 payments
Sweccha Verma    term ended 2026-10-21   autopay off, next_charge_at 2026-10-22 (past)
Rachna           term ended 2026-08-27   a trial plan left ACTIVE for three months
```

and **18 ACTIVE access rows** whose plan term had ended, 6 of them in the live class batch.
The spread that looked like a missing grace period is the same hole seen from the access
side: Nitika Maheshwari at +11 months is simply a plan nothing ever revisited.

`MAX_DAYS_PAST_EXPIRY_FOR_EMAIL = 2` governs **messaging only**, not access, and there is no
`GRACE_PERIOD` status — both still true.

Fixed in section 12.1.

---

## 7. Messaging defects

- **The pre-charge reminder carries a cancellation link**, which spec 3 forbids.
  `sb_d13_stop_notice_001` sends `suchbliss_renewal_notice_d12` including the
  stop-membership link, and its trigger exposes no `templateName`, so the client cannot
  change it.
- **Duplicate reminders:** `sb_abandoned_cart_wf` and `sb_payment_failed_wf` were both
  ACTIVE on the same 16:00 cron. Compared node by node they are identical, not merely
  similar: same `instituteId`, same `minAgeDays = 1` / `maxAgeDays = 3`,
  `planStatuses = null` on both so the query default applies to both, and the same
  `suchbliss_payment_incomplete_v2` template with the same two template vars. Every learner
  in the 1-to-3-day abandoned window was therefore messaged twice a day, up to 6 copies
  across the window. Fixed in section 12.3.
- **A one-off from 2026-10-05 is still ACTIVE:** `sb_oneoff_nitika_20261005`.
  Fixed in section 12.3.
- **Pay-to-continue** charges the full price, has **no mandate check**, and tells an audience
  whose autopay was never enabled that *we could not renew it automatically*.
- The attendance workflow is named weekly but runs daily at 21:30.

---

## 8. One user, one account

Spec 9.1 and 9.9. Four phone numbers hold more than one account, one of them **15**:

```
...9977  15 accounts   Manshu Jais | Manshu Jaiswat | Manshu Test | test manshu | testmanshu
...7707   4 accounts   919425677707 | Shreyash | Test Shreyash trial
...6839   4 accounts   Piyush Srivastava | testmanshu | Test Piyush Ji
...6839   2 accounts   Piyush Srivastava | Shuchita Srivastava
```

The phone-based trial check partly compensates by matching across accounts, but the
duplicate profiles are real.

**Open question for the client:** keying identity on the phone number means two family
members sharing a number get one trial between them. `...6839` already shows two distinct
names. The spec assumes one person per number.

---

## 9. Idempotency and the ledger

Spec 9.6. Every checkout tap inserts a new `user_plan` — Ratula produced four rows in six
minutes, all with identical `plan_id`, `payment_option_id`, invite and no coupon. The
accrual is not idempotent either, so SuchBliss carries **90 phantom `DEBIT_ACCRUAL` rows
totalling 268,344** against plans never paid; Ratula alone shows 4,800 of Due she does not
owe. `payment_log` **is** per-attempt and correct; the plan row and the accrual are not.

Spec 9.13: cancellations leave no database record at all.

Section 12.2 stops both halves recurring: the next payment supersedes the learner abandoned
siblings and reverses what they booked. It does **not** clean the existing 98 rows or the
90 standing accruals, which remain a separate data task.

---

## 10. Not verified

The three entry points and the dashboard redirect (spec 1 and 7) are frontend routing and
were not checked: whether `www.suchbliss.com`, the direct registration link and
`member.suchbliss.com` all converge on one account and redirect to the dashboard after
payment, and whether the logged-in purchase path re-checks eligibility the way the invite
form does. Class join links do point at `member.suchbliss.com`.

---

## 11. Recommended order

Sections 1, 2, 6, 7 and the forward half of 9 are done — see section 12. What is left:

1. **Section 5** — verify the mandate at signup. The alert half is done (12.4).
2. **Section 9, backward half** — clean the 98 existing abandoned rows and the 90 standing
   accruals (₹268,344), Ratula first since her 3 open ₹1,200 checkouts are still completable.
3. **Sections 3, 4, 8** — product decisions: what access an unpaid plan should grant, whether
   an active member may re-register, and whether two family members on one phone number get
   one trial or two.
4. **Section 7, first bullet** — the day-12 notice still carries the cancellation link. Needs
   a new Meta template, not a config change, and `sb_d13_trigger` exposes no `templateName`.

---

## 12. Changed on 2026-11-27

### 12.1 Lapsed memberships now end (code)

`RenewalChargeService.expireLapsedUnarmedPlans`, run daily at 15:30 IST by
`PackageSessionScheduler.expireLapsedMemberships` — half an hour after the charge sweep, so
a plan charged today is already re-armed and can never be read as lapsed. It selects ACTIVE
plans past `end_date` with no charge armed (`UserPlanRepository.findLapsedUnarmedPlansForInstitutes`)
and expires one only when **all** of these hold: not paused for an enrolment break, a
SUBSCRIPTION payment option, and `GRACE_PERIOD_DAYS` configured on the invite and elapsed.
Expiry is the existing `expirePlan`: status EXPIRED, `next_charge_at` cleared, mappings
INACTIVE.

The query fetch-joins `paymentOption`, which is load-bearing rather than an optimisation and
was missing from the first version of this change. The sweep runs on a scheduler thread with
no transaction and no open-in-view, so the plans come back detached, and `paymentOption` is a
lazy `@ManyToOne` whose proxy throws the moment the SUBSCRIPTION gate asks it for its type.
The per-plan catch would have swallowed that as one error per candidate, and the sweep would
have expired nothing while logging that it had scanned its candidates. Nothing proved the
path worked detached either way: `getPaymentOptionType` had no other caller in the codebase.

The invite gate is what makes this safe. Replayed against production on 2026-11-27:

| | plans |
|---|---|
| candidates (ACTIVE, past term, no charge armed, opted-in institutes) | 7 |
| **expired** — grace already elapsed | **5** |
| held — still inside the 2-day grace (pallavi bedi, Shumaila faizi; they expire on the 29th) | 2 |
| for contrast: no invite gate, every institute, every plan type | **6,625** |

Those 6,625 are the FREE, DONATION, ONE_TIME and CPO enrolments every institute has always
left ACTIVE past their end date. Gating on a key the institute sets itself is the difference
between enforcing a stated policy and mass-revoking access.

**No learner message is emitted.** The grace-over branch of the charge sweep sends the
could-not-renew notice, which is untrue for everyone here — they either cancelled on purpose
or never had a mandate. What a lapsed member should be told is a client decision, and that
wrong notice has already gone out once (Manasvii Dutta).

### 12.2 Duplicate checkout plans are superseded for everyone (code)

`supersedeAbandonedSubOrgSiblings` became `supersedeAbandonedSiblings`: the SUB_ORG gate is
gone and siblings are matched on the paid plan source instead, so a SUB_ORG payment still
never touches a USER plan or the reverse. On payment, the learner earlier abandoned attempts
for the same (user, invite) have their ACTIVE mappings moved onto the paid plan, duplicates
by package session retired, and the sibling set CANCELED — as before, now for individual
learners too, who retry checkouts far more often than sub-org admins.

It also reverses what each abandoned attempt booked, via the new
`UserAccountLedgerService.reverseOutstandingDebitForSource`. That posts a DEBIT_REVERSAL
carrying the original accrual currency and due date, so it nets out of the past-due bucket as
well as the total. The amount is what is **still outstanding** — accruals, less reversals,
less credits — not the gross accrual, which also makes a second call reverse nothing.

That last point was a defect in the first version of this change, caught on self-review.
`debitNetBySourceId` is accruals minus reversals and knows nothing about payments, so a
source already paid or waived still reports its full amount. Platform-wide, 1,474 unpaid
sibling plans are reachable by this code and **two carry a full CREDIT_PAYMENT against the
same source** (accrued 1,999, credited 1,999, nothing owed); reversing the gross accrual
would have posted a second 1,999 on top of a payment and left the learner holding a credit
they never had.

Note the reach: the 98 rows are the SuchBliss measurement, but this code is not
institute-scoped. It fires wherever a payment activates a plan with same-source unpaid
siblings on the same invite — 1,474 rows as of 2026-11-27. Access is never lost: mappings
move to the paid plan, and only duplicates of a session the paid plan already grants are
retired. The 98 rows and ₹268,344 already standing are untouched; this stops the number
growing.

### 12.3 Config, applied to production

- `3da9sr`, `0yoz9t` and `fqmn0c` now carry the same `AUTOPAY_SETTING` as the five working
  invites — `ENABLED`, `TRIAL_DAYS 14`, `GRACE_PERIOD_DAYS 2`, `CHARGE_LEAD_DAYS 1`,
  `AUTH_ENABLED`, `MONDAY` / `Asia/Kolkata`. All eight entry points are now identical, which
  is what the spec asks for. Existing keys on each invite were preserved and
  `postformfillConfiguration` was not touched. These are live doors, not dead ones — 3da9sr
  took a signup on 2026-10-04 and broke it — so they were repaired rather than deactivated.
- The same three invites gained the triggers the other five already had: PAYMENT_SUCCESS on
  `suchbliss_welcome_wa_wf` and on `sb_renewal_confirmation_001`, and SUBSCRIPTION_CANCELLED
  on `sb_cancel_winback_001`. Nine rows, cloned from the `xbat86` triggers with each clone
  pointed at its own invite.
- `sb_payment_failed_wf` and its schedule set INACTIVE (the duplicate of
  `sb_abandoned_cart_wf`, which stays ACTIVE).
- `sb_oneoff_nitika_20261005` set INACTIVE.

Rollback: `C:\tmp\suchbliss_config_rollback.sql`.

### 12.4 A silently skipped renewal is now loud (code)

`RenewalChargeService` logged the no-ACTIVE-mandate skip at WARN. It is now ERROR and names
the plan, the learner and the mandate status. This is a paying member whose renewal silently
does not happen: the plan reads ACTIVE, the payment history reads PAID, finance reconciles,
and the only trace was one warn line among thousands. Jack Root and Neeraj held paid ACTIVE
SuchBliss plans for months this way.

### 12.5 Trial eligibility (code, from the earlier pass)

Section 1, unchanged: the mapping arm and the `end_date` clause are gone from both
eligibility queries. 19 phone numbers regain a wrongly burned trial, 1 (Richa Arora) is
newly blocked, 56 are unaffected.

---

## 13. Welcome routing (2026-11-28)

Audited after the lapsed-expiry deploy, by replaying every send against the plan that
triggered it. Two of the three things flagged on first reading were real; one was not.

### 13.1 Not a defect: the welcome-back branch

`suchbliss_welcome_back_v1` has never sent, which first read as broken. It is not. The
branch and the `returningLearner` flag that drives it landed on **2026-11-25 20:35**
(`aad7eccc58`, node `suchbliss_welcome_back_send`), and **no enrolment has happened since**.
Zero sends is the expected state, not a fault. Recorded because the measurement looks
alarming on its own.

### 13.2 Real: a full-price learner was told their free trial was confirmed

`welcomeList` fired on `returningLearner != true` and nothing else, so a learner paying the
full price who had no earlier membership was greeted with the trial message. The 25 Nov
guard catches a **returning** learner, so the remaining audience is the genuinely new
full-price learner, and that is the common case: of 20 full-price enrolments in 90 days,
**15 were genuinely new** and 5 returning.

`PaymentLogService` already published `membershipType` as TRIAL or PAID for precisely this
decision, and its own comment says to gate the trial message on it. No node read it -- a
query across every institute found `membershipType` referenced by **zero** nodes and
`returningLearner` by exactly one, SuchBliss's own transform, so the blast radius was one
institute.

Three mutually exclusive branches now:

| context | message |
|---|---|
| `membershipType == TRIAL` | `suchbliss_trial_confirmed_v5` |
| `PAID` and `returningLearner == true` | `suchbliss_welcome_back_v1` |
| `PAID` and not returning | `suchbliss_payment_received_updated` |

Replayed over all 51 enrolments of the last 90 days: 31 trial, 5 welcome-back, 15 new-paid,
**0 silent and 0 double sends**. Exactly one branch fires per learner.

`renewal != true` already means the context came from `PaymentLogService`, because
`RenewalPaymentService.emitRenewalEvent` sets `renewal = true` unconditionally for both of
its PAYMENT_SUCCESS call sites. So `membershipType` is always present on this path and
gating on it cannot silence a message that used to send.

The new-paid branch also requires `planEndDateLabel`, which the code below publishes. That
is deliberate: until the code is deployed the branch stays silent rather than sending a
template with an empty parameter, which Meta rejects. Before the deploy a first-time paid
member gets nothing, which is still better than being told a free trial is confirmed.

### 13.3 Real: a welcome that reached nobody

Name and phone are resolved inside `PaymentLogService` from the auth service, in a
`try/catch` that only logs a warning. When that lookup returned nothing the context carried
no phone, the send expression evaluated to an empty list, and the run was recorded
**COMPLETED having messaged nobody** -- indistinguishable from nothing to do. Four learners
were enrolled and charged without a welcome that way (Priyanka Gulia 2 Sep, Vibhuti grover
24 Sep, Nitika Maheshwari 4 Oct, Ruchi Dhir 21 Oct); each had a trigger on its invite and an
execution that ran and sent nothing, which is how the cause was isolated.

`fillMissingLearnerContact` now falls back to the learner record for whichever field is
missing, never overwriting one the auth service supplied, and logs at ERROR when a phone is
still absent afterwards.

### 13.4 Checked and unaffected by the lapsed sweep

The sweep sets plans EXPIRED and mappings INACTIVE at 15:30, and `sb_paytocontinue_001` runs
at 18:00 and does select `up.status IN (CANCELED, PAYMENT_FAILED, EXPIRED)`. It is not
affected: its window is `end_date` within one day back and two ahead, and it already matched
`auto_renewal_enabled = false`, which is exactly what a stranded plan looked like before.
Measured both ways -- **0 recipients now, 0 with the 7 forced to EXPIRED, 0 newly messaged**.
Win-back is event-driven on a cancellation event, which `expirePlan` does not emit. The daily
class reminder and attendance recap key on ACTIVE mappings, so a lapsed learner simply leaves
the roster with no message, which remains the open client decision.

### 13.6 The 1-rupee trap, and why section 13.2 stands

Section 13.2 was challenged on a good question: if a first-timer always gets the trial now,
how can anyone be new AND pay full price? Chasing that produced a wrong answer first, so
both the wrong answer and the evidence that settled it are recorded here.

The wrong answer was that `is_trial = false` plans which took a 1-rupee first payment are
mislabelled trials, which would have made 13.2 a regression affecting 20 learners to fix 4.
The welcome config was rolled back on that basis and then restored.

**What settles it: 1 rupee is also the mandate-authorisation charge.** Razorpay autopay
registration takes 1 rupee to authorise the mandate, so a full-price member starts with a
1-rupee payment too. Counted across every SuchBliss plan:

| `is_trial` | shape | plans | what it is |
|---|---|---|---|
| true | 1 rupee, and **never a second payment** | 59 | a real trial |
| false | 1 rupee **then the full charge 2-13 days later** | 20 | full price, the 1 rupee was mandate setup |
| false | a single full-price charge | 4 | full price, no mandate charge |

**0 of 59** `is_trial = true` plans ever took a second PAID payment, and only 2 ever took a
full-price one, so a trial plan is a 1-rupee-only artifact that never converts in place. The
1-rupee log carries `charge_automatically = true` and a Razorpay `customer_id`; the real
charge carries neither. A 2-day gap between the two cannot be a 14-day trial.

Consequences:

- `is_trial` is accurate for these rows, so `membershipType` is safe to gate the welcome on
  and 13.2 stands. The full-price audience is 24 plans, not 4.
- **The first PAID amount is NOT a usable discriminator**, because 1 rupee appears in both
  populations. A proposal to re-key trial eligibility on it was abandoned for that reason.
- **The eligibility hole claimed during that detour does not exist.** PR #3931 keys on
  `is_trial = true` AND a PAID payment, and those 20 plans were never trials, so no phone
  number regains a trial through this route.
