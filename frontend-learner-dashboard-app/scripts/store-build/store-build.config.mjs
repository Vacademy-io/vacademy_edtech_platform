/**
 * Store build: what an Apple App Store bundle (iOS, Mac App Store) must NOT contain.
 *
 * Why this exists: App Review scans the binary, not just the screens. A white-label iOS app was
 * rejected in December 2026 under Guideline 2.5.19 ("hidden features") because the shared web
 * bundle carried card payment / checkout code for every gateway, plus the bundle ids, names and
 * logos of every other white-label app. Hiding that UI at runtime on iOS (ios-iap-compliance.ts)
 * is not enough: the code itself must not be in the store binary.
 *
 * A store build is `VITE_STORE_APP_ID=<bundle id> pnpm build` (see scripts/store-build/README.md).
 * It replaces the modules below with inert stand-ins, keeps only the app's own flavor entry and
 * brand files, turns OTA off for apps that set otaOffInAppleStoreBuild, and then FAILS if anything
 * in `forbidden` is still in the output.
 * When the build fails on a new file, add that file to `stripModules` (or move the gateway code
 * into a file that is already listed) — do not loosen the patterns.
 */

/**
 * Source files (relative to src/) replaced by inert stand-ins with the same export names.
 * Components render nothing, *Provider / *Wrapper pass their children through, hooks return an
 * inert value. Every file here is payment / checkout UI that native Apple builds already hide.
 * A listed file that no longer exists fails the build, so renames are caught.
 */
export const stripModules = [
    // Gateway forms, wrappers and hooks (enroll-by-invite flow, reused by most checkouts)
    "components/common/enroll-by-invite/-components/stripe-checkout-form.tsx",
    "components/common/enroll-by-invite/-components/razorpay-checkout-form.tsx",
    "components/common/enroll-by-invite/-components/cashfree-checkout-form.tsx",
    "components/common/enroll-by-invite/-components/eway-card-form.tsx",
    "components/common/enroll-by-invite/-components/stripe-payment-wrapper.tsx",
    "components/common/enroll-by-invite/-components/payment-gateway-wrapper.tsx",
    "components/common/enroll-by-invite/-hooks/use-stripe-payment.ts",
    "components/common/enroll-by-invite/-hooks/use-eway.ts",
    "components/common/enroll-by-invite/-contexts/eway-context.tsx",
    "components/common/enroll-by-invite/-contexts/razorpay-context.tsx",
    "components/common/enroll-by-invite/-utils/eway-encryption.ts",
    // Redirect gateways: payment initiation, return URLs, status polling
    "services/cashfree-payment.ts",
    "services/phonepe-payment.ts",
    "services/easebuzz-payment.ts",
    "services/donation-payment.ts",
    // Saved cards, invoices, renewals, donations
    "components/common/user-profile/payment-billing/stripe-card-update.tsx",
    "components/common/user-profile/payment-billing/eway-card-update.tsx",
    "components/common/invoice-payment/public-invoice-gateway.tsx",
    "components/common/subscription/EwayRenewalCardDialog.tsx",
    "components/common/donation/DonationPaymentForm.tsx",
    "routes/courses/-components/donation/PaymentForm.tsx",
    "routes/courses/-components/donation/DonationPaymentStep.tsx",
    // Course purchase dialogs
    "routes/$tagName/-components/EnrollmentPaymentDialog.tsx",
    "routes/study-library/courses/course-details/-services/stripe-card.ts",
    "routes/study-library/courses/course-details/-components/payment-dialogs/vendor-checkout.ts",
    "routes/study-library/courses/course-details/-components/payment-dialogs/OneTimePaymentDialog.tsx",
    "routes/study-library/courses/course-details/-components/payment-dialogs/SubscriptionPaymentDialog.tsx",
    "routes/study-library/courses/course-details/components/dialogs/payment-dialogs/OneTimePaymentDialog.tsx",
    "routes/study-library/courses/course-details/components/dialogs/payment-dialogs/SubscriptionPaymentDialog.tsx",
    // Website storefront (shop sections, cart, checkout): entry.tsx is the whole shop chunk
    "routes/$tagName/-components/commerce/entry.tsx",
    "routes/$tagName/-components/commerce/logic/razorpay.ts",
    "routes/$tagName/-components/components/CheckoutForm.tsx",
];

/** npm packages replaced by inert stand-ins (every file inside them, any subpath). */
export const stubPackages = [
    "@stripe/stripe-js",
    "@stripe/react-stripe-js",
    "@cashfreepayments/cashfree-js",
];

/**
 * Payment script hosts. Any string literal pointing at one of them, in a module that is not
 * stripped above, is rewritten to "about:blank" so nothing can load the gateway. The same
 * hosts are forbidden in the output (below).
 */
export const paymentHosts = [
    "js.stripe.com",
    "checkout.stripe.com",
    "checkout.razorpay.com",
    "api.razorpay.com",
    "sdk.cashfree.com",
    "secure.ewaypayments.com",
    "api.ewaypayments.com",
    "mercury.phonepe.com",
    "api.phonepe.com",
    "secure.payu.in",
    "www.paypal.com",
];

/**
 * Files in public/ (copied as-is into the bundle) that belong to ONE brand. A store build
 * deletes every entry not owned by its own app id. Owners are matched by appName in
 * flavor.config.ts, so all of a brand's bundle ids share them.
 * Add a brand's logo / splash here when it is dropped into public/.
 */
export const brandPublicFiles = {
    "Enark-Splash.png": "Uplift Teacher Training",
    "EnarkLogo.png": "Uplift Teacher Training",
    "SN-icon.jpeg": "Shiksha Nation",
    "SN-logo.jpeg": "Shiksha Nation",
    "SN-splash.png": "Shiksha Nation",
    "chanakaya-ias-logo.png": "Chanakya IAS Academy",
    "edzumo-logo.png": "Edzumo",
    "fivesep-logo.png": "iThinkers by Fivesep",
    "fivesep-splash.png": "iThinkers by Fivesep",
    "sadbhavnalogofinal.png": "Sadbhavana",
    "sevencs-logo.png": "The 7Cs",
    "sevencs-splash.png": "The 7Cs",
    "firebase-messaging-sw.seven_cs.js": "The 7Cs",
    "ssdc-logo.png": "SSDC Horizon",
    "ssdc-splash.png": "SSDC Horizon",
    "stemx-logo.png": "STEMx Education",
    // Not white-label apps, but other organisations all the same
    "code-circle.svg": "Code Circle",
    "images/codeCircleLogo.png": "Code Circle",
    "tutezy-logo.png": "Tutezy",
};

/**
 * Paths in public/ that only make sense on the web host and are deleted from a store bundle.
 * `.well-known/assetlinks.json` lists every Android app's package name.
 */
export const webOnlyPublicPaths = [".well-known", "_headers", "_routes.json"];

/**
 * Patterns that fail the build when found in any text file of the output. `paymentHosts` and
 * every OTHER brand's bundle id (from flavor.config.ts) are added at check time.
 */
export const forbiddenPatterns = [
    { id: "stripe-sdk", re: /stripe\.elements\(|confirmCardPayment|createPaymentMethod\b/ },
    { id: "razorpay-sdk", re: /new\s+(?:window\.)?Razorpay\(/ },
    { id: "cashfree-sdk", re: /cashfree\.checkout\(/i },
    { id: "eway-sdk", re: /eCrypt\.encryptValue/ },
];

/**
 * Brand names that only warn (they appear in copy such as a footer link and are reviewed by a
 * person, not the build). Every OTHER brand's appName from flavor.config.ts is added at check time.
 */
export const warnBrandNames = ["Code Circle", "codecircle.org", "Tutezy", "tutezy.ai", "shikshanation.com"];

/**
 * Two flavor.config.ts appNames name the same brand. Entries for one brand are not spelt
 * the same everywhere ("the7cs" / "The 7Cs", "SSDC HORIZON" / "SSDC Horizon"), so compare
 * lower-case letters and digits only, ignoring a leading "the".
 */
export const sameBrand = (a, b) => {
    const norm = (s) => String(s).toLowerCase().replace(/[^a-z0-9]/g, "").replace(/^the/, "");
    return norm(a) === norm(b);
};
