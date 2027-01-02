/** The voice the learner's own device already has. Free, and works offline. */

const SCRIPTS: [RegExp, string][] = [
  [/[ऀ-ॿ]/g, "hi-IN"],
  [/[ঀ-৿]/g, "bn-IN"],
  [/[਀-੿]/g, "pa-IN"],
  [/[઀-૿]/g, "gu-IN"],
  [/[଀-୿]/g, "or-IN"],
  [/[஀-௿]/g, "ta-IN"],
  [/[ఀ-౿]/g, "te-IN"],
  [/[ಀ-೿]/g, "kn-IN"],
  [/[ഀ-ൿ]/g, "ml-IN"],
  [/[؀-ۿ]/g, "ar-SA"],
  [/[Ѐ-ӿ]/g, "ru-RU"],
];

/** Latin-script languages of the app itself; any other Latin text is read as English. */
const LATIN_UI = new Set(["es", "fr"]);

export function languageOf(text: string, uiLanguage = "en"): string {
  let best = "";
  let most = 0;
  for (const [script, locale] of SCRIPTS) {
    const n = text.match(script)?.length ?? 0;
    if (n > most) {
      most = n;
      best = locale;
    }
  }
  const latin = text.match(/[A-Za-z]/g)?.length ?? 0;
  if (best && most * 2 >= latin) return best;
  const ui = uiLanguage.slice(0, 2).toLowerCase();
  return LATIN_UI.has(ui) ? ui : "en-IN";
}

const synth = (): SpeechSynthesis | null =>
  typeof window !== "undefined" && "speechSynthesis" in window && "SpeechSynthesisUtterance" in window
    ? window.speechSynthesis
    : null;

const tag = (lang: string) => lang.replace("_", "-").toLowerCase();

export function pickVoice(voices: SpeechSynthesisVoice[], language: string): SpeechSynthesisVoice | null {
  const base = language.slice(0, 2).toLowerCase();
  const score = (v: SpeechSynthesisVoice) =>
    (tag(v.lang) === language.toLowerCase() ? 4 : 0) +
    (/natural|neural|enhanced|premium|google/i.test(v.name) ? 2 : 0) +
    (v.default ? 1 : 0);
  return (
    voices
      .filter((v) => tag(v.lang).slice(0, 2) === base)
      .sort((a, b) => score(b) - score(a))[0] ?? null
  );
}

/** False when this device cannot speak the language (or cannot speak at all). */
export function deviceSpeaks(language: string): boolean {
  const s = synth();
  if (!s) return false;
  const voices = s.getVoices();
  // Some browsers list their voices late: an empty list is not a "no".
  return voices.length === 0 || pickVoice(voices, language) !== null;
}

/** Call inside the tap: iPhones only speak later if speech began with a gesture. */
export function primeDevice() {
  const s = synth();
  if (!s) return;
  s.cancel();
  s.getVoices();
  s.speak(new SpeechSynthesisUtterance(""));
}

export const stopDevice = () => synth()?.cancel();

export function speakOnDevice(
  text: string,
  language: string,
  rate: number,
  done: (ok: boolean) => void,
): void {
  const s = synth();
  if (!s) {
    done(false);
    return;
  }
  const u = new SpeechSynthesisUtterance(text);
  const voice = pickVoice(s.getVoices(), language);
  if (voice) u.voice = voice;
  u.lang = voice?.lang ?? language;
  u.rate = rate;
  let over = false;
  const finish = (ok: boolean) => {
    if (over) return;
    over = true;
    window.clearTimeout(timer);
    done(ok);
  };
  u.onend = () => finish(true);
  u.onerror = () => finish(false);
  // Some browsers never report the end of an utterance; do not wait for ever.
  const timer = window.setTimeout(() => finish(true), 6000 + (text.length * 130) / rate);
  s.speak(u);
}
