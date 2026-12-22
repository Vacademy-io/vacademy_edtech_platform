/**
 * The site-level settings of the course page's "Enroll" popup
 * (catalogue globalSettings.enrollForm, edited in the website builder under
 * Global Settings → Enrollment form). Absent keys keep the old popup: email
 * OTP and only name + email + phone.
 */
export type EnrollVerification = "email" | "phone" | "either";

export interface EnrollFormSettings {
  verification?: EnrollVerification;
  askDefaultFields?: boolean;
}

export const enrollVerificationOf = (
  settings: EnrollFormSettings | undefined | null,
): EnrollVerification => {
  const v = settings?.verification;
  return v === "phone" || v === "either" ? v : "email";
};
