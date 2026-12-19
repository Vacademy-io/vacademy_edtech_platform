/**
 * Sign-in page for a learner whose passwordless link was refused (no login code, or an expired
 * one): the username is filled in, and after signing in any way the portal offers they come back
 * to the page the link was for, so a class link still ends in the class.
 *
 * @param pathname path of the link, without its query (a login code must never be carried over)
 */
export const refusedLinkSignInHref = (username: string, pathname: string): string => {
  let path = pathname;
  try {
    // The router matches the plain path; it encodes it again itself.
    path = decodeURIComponent(pathname);
  } catch {
    // not encoded
  }
  return `/login?username=${encodeURIComponent(username)}&redirect=${encodeURIComponent(path)}`;
};
