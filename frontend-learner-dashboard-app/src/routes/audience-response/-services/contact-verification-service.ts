import axios from "axios";
import { BASE_URL } from "@/constants/urls";

/**
 * One-time codes for a lead list's Email / Phone fields, as the lead filling the
 * form gets them. The list's own setting decides the sender and template on the
 * server; this only names the list, the channel and the value.
 *
 * Kept in step with frontend-admin-dashboard/src/services/audience-contact-verification.ts,
 * which writes `setting_json.contactVerification`.
 */

const VERIFICATION_BASE = `${BASE_URL}/admin-core-service/open/v1/audience/verification`;

export type ContactChannel = "EMAIL" | "PHONE";

export interface ListVerification {
  /** The lead must verify the email typed in the form. */
  email: boolean;
  /** The lead must verify the phone typed in the form. */
  phone: boolean;
}

/** Reads which channels the public form must verify. Anything unreadable means "none". */
export const parseListVerification = (settingJson?: string | null): ListVerification => {
  try {
    const root = settingJson ? JSON.parse(settingJson) : {};
    const cv = root?.contactVerification ?? {};
    const onForm = (c: { enabled?: unknown; onForm?: unknown } | undefined) =>
      c?.enabled === true && c?.onForm !== false;
    return { email: onForm(cv.email), phone: onForm(cv.phone) };
  } catch {
    return { email: false, phone: false };
  }
};

const messageOf = (error: unknown, fallback: string) => {
  if (axios.isAxiosError(error)) {
    const data = error.response?.data as
      | { message?: string; ex?: string; error?: string }
      | string
      | undefined;
    if (typeof data === "string" && data.trim() && data.length < 200) return data;
    if (data && typeof data === "object") return data.message || data.ex || data.error || fallback;
  }
  return fallback;
};

export const sendContactCode = async (args: {
  instituteId: string;
  audienceId: string;
  channel: ContactChannel;
  value: string;
  name?: string;
}): Promise<void> => {
  try {
    await axios.post(`${VERIFICATION_BASE}/send`, {
      institute_id: args.instituteId,
      audience_id: args.audienceId,
      channel: args.channel,
      entry: "FORM",
      value: args.value,
      name: args.name,
    });
  } catch (error) {
    throw new Error(messageOf(error, "Couldn't send the code. Please check and try again."));
  }
};

/** A wrong code is an answer (verified: false), not an error. */
export const checkContactCode = async (args: {
  instituteId: string;
  audienceId: string;
  channel: ContactChannel;
  value: string;
  otp: string;
}): Promise<{ verified: boolean; message?: string }> => {
  try {
    const { data } = await axios.post(`${VERIFICATION_BASE}/verify`, {
      institute_id: args.instituteId,
      audience_id: args.audienceId,
      channel: args.channel,
      value: args.value,
      otp: args.otp,
    });
    return { verified: data?.verified === true, message: data?.message };
  } catch (error) {
    throw new Error(messageOf(error, "Couldn't check the code. Please try again."));
  }
};
