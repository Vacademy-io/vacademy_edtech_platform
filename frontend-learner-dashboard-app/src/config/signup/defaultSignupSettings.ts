export type StudentSignupProvider = 'google' | 'github' | 'emailOtp' | 'phoneOtp';
export type StudentDefaultProvider = StudentSignupProvider;
export type UsernameStrategy = 'email' | 'random' | 'manual' |  "both"|' ';
export type PasswordStrategy = 'manual' | 'autoRandom' | ' ';
export type PasswordDelivery = 'showOnScreen' | 'sendEmail' | ' ' | 'none';

export const defaultSignupSettings = {

  providers: {
    google: true,
    github: true,
    emailOtp: true,
    defaultProvider: "emailOtp",
  },
  googleSignupMode: "askCredentials" as const, // Retained for compatibility, but logic now uses username/passwordStrategy
  githubSignupMode: "askCredentials" as const, // Retained for compatibility, but logic now uses username/passwordStrategy
  emailOtpSignupMode: "askCredentials" as const, // Retained for compatibility, but logic now uses username/passwordStrategy
  usernameStrategy: "manual" as UsernameStrategy,
  passwordStrategy: "manual" as PasswordStrategy,
  passwordDelivery: "none" as PasswordDelivery,
};

export type SignupProviders = {
  google: boolean;
  github: boolean;
  emailOtp: boolean;
  /**
   * Sign up by a WhatsApp code to the learner's number. Off when absent, so
   * institutes that never saved it keep the old box. Email is still asked
   * after the number is verified: accounts need one.
   */
  phoneOtp?: boolean;
  defaultProvider: StudentDefaultProvider;
};

export type SignupSettings = {
  providers: SignupProviders;
  googleSignupMode: "direct" | "askCredentials"; // Retained for compatibility
  githubSignupMode: "direct" | "askCredentials"; // Retained for compatibility
  emailOtpSignupMode: "direct" | "askCredentials"; // Retained for compatibility
  usernameStrategy: UsernameStrategy;
  passwordStrategy: PasswordStrategy;
  passwordDelivery: PasswordDelivery;
};

export default defaultSignupSettings;
