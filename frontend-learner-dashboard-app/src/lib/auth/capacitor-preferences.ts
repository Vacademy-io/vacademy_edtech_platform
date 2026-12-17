import { Preferences } from "@capacitor/preferences";

/**
 * Tiny key/value helpers over Capacitor Preferences. They live here, not in the
 * login form, because route guards (`beforeLoad`) import them and a guard's
 * imports load with the app: importing them from login-form.tsx dragged the whole
 * login screen (and the catalogue code it uses) into the first download.
 */
export const getFromStorage = async (key: string) => {
  const result = await Preferences.get({ key });
  return result.value;
};

export const setToStorage = async (key: string, value: string) => {
  await Preferences.set({ key, value });
};
