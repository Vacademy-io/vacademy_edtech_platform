import axios from "axios";
import { BASE_URL } from "@/constants/urls";
import { TokenKey } from "@/constants/auth/tokens";
import { identifyUser } from "@/lib/analytics";
import { getTokenDecodedData, setTokenInStorage } from "@/lib/auth/sessionUtility";
import { fetchAndStoreInstituteDetails } from "@/services/fetchAndStoreInstituteDetails";
import { fetchAndStoreStudentDetails } from "@/services/studentDetails";
import { getStudentDisplaySettings } from "@/services/student-display-settings";
import type { IntakeChoices } from "@/routes/audience-response/-utils/intake-choices";

const linkUrl = (code: string) =>
  `${BASE_URL}/admin-core-service/open/v1/apply/${encodeURIComponent(code)}`;

export interface ApplyPage {
  state: "OPEN" | "APPLIED" | "CLOSED";
  institute_id: string;
  institute_name: string;
  first_name: string | null;
  closes_on: string | null;
  choices: IntakeChoices;
  /** What they enquired about, picked already. */
  chosen: string[];
  /** Who signs in to continue an application that exists. */
  username: string | null;
}

export interface Tokens {
  accessToken: string;
  refreshToken: string;
}

export const getApplyPage = async (code: string): Promise<ApplyPage> =>
  (await axios.get(linkUrl(code))).data;

/** Tokens come back only for somebody who has never had an account in use; null = sign in with a code. */
export const startApplication = async (
  code: string,
  programmeIds: string[]
): Promise<Tokens | null> => {
  const { data } = await axios.post(linkUrl(code), { programme_ids: programmeIds });
  return data?.access_token
    ? { accessToken: data.access_token, refreshToken: data.refresh_token }
    : null;
};

/** Leaves behind what every sign-in does, so the application page opens signed in. */
export const keepSignedIn = async (instituteId: string, tokens: Tokens) => {
  await setTokenInStorage(TokenKey.accessToken, tokens.accessToken);
  await setTokenInStorage(TokenKey.refreshToken, tokens.refreshToken);
  const person = getTokenDecodedData(tokens.accessToken);
  if (!person?.user) throw new Error("Sign-in gave no account");
  identifyUser(person.user, { username: person.username, email: person.email });
  await fetchAndStoreInstituteDetails(instituteId, person.user);
  getStudentDisplaySettings(true);
  await fetchAndStoreStudentDetails(instituteId, person.user);
};
