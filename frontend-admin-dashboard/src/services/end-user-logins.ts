import { END_USER_LOGINS } from '@/constants/urls';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';

/**
 * Log out everywhere: ends every login of this user on every device. For your own account the
 * device you are on stays signed in. Takes a few minutes to reach every part of the platform.
 */
export const endUserLogins = async (userId: string): Promise<void> => {
    await authenticatedAxiosInstance.post(END_USER_LOGINS, [userId]);
};
