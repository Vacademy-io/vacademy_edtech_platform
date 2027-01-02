import type { CapacitorConfig } from "@capacitor/cli";

const config: CapacitorConfig = {
  // server: {
  //   url: "http://192.168.31.249:8100/",
  //   cleartext: true,
  // },

  // A store build passes its own bundle id and name (scripts/store-build/README.md),
  // so the capacitor.config.json copied into the app names that app, not this default.
  appId: process.env.CAP_APP_ID || "io.vacademy.student.app",
  appName: process.env.CAP_APP_NAME || "Vacademy Learner",
  // appName: "SSDC Horizon",
  webDir: "dist",
  android: {
    allowMixedContent: true,
  },
  plugins: {
    CapacitorUpdater: {
      autoUpdate: false,
    },
    PrivacyScreen: {
      enable: true,
      preventScreenshots: true,
    },
    // @capacitor/push-notifications — kept for backward compat (Android channel creation)
    PushNotifications: {
      presentationOptions: ["badge", "sound", "alert"],
    },
    // @capacitor-firebase/messaging — primary FCM plugin used on Android & iOS
    FirebaseMessaging: {
      presentationOptions: ["badge", "sound", "alert"],
    },
  },
};

export default config;
