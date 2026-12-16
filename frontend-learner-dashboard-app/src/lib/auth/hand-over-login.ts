import axios from "axios";
import { TokenKey } from "@/constants/auth/tokens";
import { BASE_URL } from "@/constants/urls";

/**
 * The address that opens the teacher portal signed in. It gets a login of its own: if both sites
 * held the same refresh token, each renewal on one would use up the other's.
 */
export const teacherPortalUrl = async (host: string): Promise<string> => {
  let accessToken = localStorage.getItem(TokenKey.accessToken);
  let refreshToken = localStorage.getItem(TokenKey.refreshToken);
  if (refreshToken) {
    try {
      // The staff route: a device limit for learners does not apply to the teacher portal.
      const { data } = await axios.post(
        `${BASE_URL}/auth-service/v1/refresh-token`,
        { token: refreshToken, separate: true },
        { timeout: 10000 },
      );
      if (data?.accessToken && data?.refreshToken) {
        accessToken = data.accessToken;
        refreshToken = data.refreshToken;
      }
    } catch {
      // Hand over this site's own login, as before.
    }
  }
  return `https://${host}/auth-transfer?accessToken=${accessToken}&refreshToken=${refreshToken}`;
};
