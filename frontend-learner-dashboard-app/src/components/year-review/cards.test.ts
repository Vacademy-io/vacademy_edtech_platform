import { beforeAll, describe, expect, it } from "vitest";
import i18next, { type TFunction } from "i18next";
import en from "@/locales/en/yearReview.json";
import { bestMonths, pictureText, storyCards } from "./cards";
import type { YearReview, YearStoryData } from "./year-review";

let t: TFunction<"yearReview">;

beforeAll(async () => {
  const i18n = i18next.createInstance();
  await i18n.init({
    lng: "en",
    ns: ["yearReview"],
    resources: { en: { yearReview: en } },
    interpolation: { escapeValue: false },
  });
  t = i18n.getFixedT("en", "yearReview") as unknown as TFunction<"yearReview">;
});

const full: YearStoryData = {
  kind: "full",
  first_name: "Asha",
  days: 23,
  months: [0, 0, 0, 0, 7, 2, 0, 5, 4, 3, 2, 0],
  first_day: "2026-05-18",
  classes: 1,
  lessons: 31,
  tests: 4,
  weeks: 6,
  weekday: 6,
  hour: 19,
};

const dancer: Partial<YearStoryData> = {
  activity: "dance",
  member_since: "2021-07-04",
  classes: 48,
  teacher: "Meera",
  records_from_month: 6,
  hour: null,
};

const review = (story: Partial<YearStoryData>, closing?: string): YearReview => ({
  available: true,
  year: 2026,
  story: { ...full, ...story },
  theme: { name: "Green School", bg: "black", fg: "white", alt: "white", alt_fg: "black", dot: "red", btn_fg: "white" },
  closing_message: closing,
});

const cards = (story: Partial<YearStoryData> = {}, closing?: string) => storyCards(review(story, closing), t);
const card = (key: string, story: Partial<YearStoryData> = {}, closing?: string) =>
  cards(story, closing).find((each) => each.key === key);
const picture = (story: Partial<YearStoryData> = {}) => pictureText(review(story), t);

describe("storyCards", () => {
  it("tells a full year in seven screens", () => {
    expect(cards().map((each) => each.key)).toEqual(["opening", "days", "dots", "counts", "month", "weeks", "closing"]);
    expect(card("opening")?.title).toBe("Asha, this was your 2026");
    expect(card("days")).toMatchObject({ number: "23", title: "days you showed up to learn", text: "Your first was on 18 May." });
    expect(card("dots")?.text).toBeUndefined();
    expect(card("weeks")?.text).toBe(
      "That was your longest run. Saturday was your favourite day, and you studied most around 7 in the evening.",
    );
    expect(card("closing")).toMatchObject({ title: "Here's to 2027", signature: "Team Green School" });
  });

  it("leaves out what the learner did only once", () => {
    expect(card("counts")?.rows).toEqual([
      { value: "31", label: "lessons opened" },
      { value: "4", label: "tests taken" },
    ]);
    expect(card("counts", { lessons: 1, tests: 0 })).toBeUndefined();
  });

  it("does not hold up a handful of days as a number", () => {
    const few = { days: 9, months: [0, 0, 0, 0, 5, 2, 0, 0, 0, 0, 2, 0], weeks: 2 };
    expect(cards(few).map((each) => each.key)).toEqual(["opening", "dots", "counts", "weekday", "closing"]);
    expect(card("dots", few)?.text).toBe("Your first was on 18 May.");
    expect(card("dots", { ...few, ...dancer })?.text).toBe("Counting from June, when our attendance records begin.");
    expect(picture(few).line).toBe("Learning with Green School");
    expect(card("days", { days: 10 })?.number).toBe("10");
  });

  it("names two best months, and none when more tie", () => {
    expect(bestMonths(full.months)).toEqual([4]);
    expect(card("month", { months: [0, 0, 0, 0, 7, 7, 0, 0, 0, 0, 0, 0] })).toMatchObject({
      title: "May and June were your best months",
      text: "You studied on 7 days in each.",
    });
    expect(card("month", { months: [2, 2, 2, 0, 0, 0, 0, 0, 0, 0, 0, 0] })).toBeUndefined();
    expect(bestMonths([0, 0, 0])).toEqual([]);
  });

  it("shows the favourite day instead of a short run of weeks", () => {
    expect(card("weeks", { weeks: 3 })).toBeUndefined();
    expect(card("weekday", { weeks: 3 })).toMatchObject({
      title: "Saturday was your favourite day",
      text: "You studied most around 7 in the evening.",
    });
    expect(card("weekday", { weeks: 3, hour: 0 })?.text).toBe("You studied most around 12 at night.");
    expect(card("weekday", { weeks: 3, weekday: null })).toBeUndefined();
  });

  it("speaks of dance and of the years together to a dance school's learner", () => {
    expect(card("days", dancer)).toMatchObject({
      title: "days you came to dance",
      text: "Counting from June, when our attendance records begin.",
    });
    expect(card("dots", dancer)?.title).toBe("Every dot is a day you danced");
    expect(card("years", dancer)).toMatchObject({
      number: "5",
      title: "years with Green School",
      text: "You joined in July 2021. From June on, you came to 48 classes with Meera.",
    });
    expect(card("counts", dancer)).toBeUndefined();
    expect(card("years", { ...dancer, records_from_month: null })?.text).toBe(
      "You joined in July 2021. In 2026 you came to 48 classes with Meera.",
    );
    expect(card("years", { member_since: "2025-07-04" })).toBeUndefined();
  });

  it("mentions the start of the records only to a learner who was there before", () => {
    expect(card("days", { ...dancer, member_since: "2026-06-20" })?.text).toMatch(/^Counting from June/);
    expect(card("days", { ...dancer, member_since: null })?.text).toMatch(/^Counting from June/);
    expect(card("days", { ...dancer, member_since: "2026-07-01", first_day: "2026-07-03" })?.text).toBe(
      "Your first was on 3 July.",
    );
  });

  it("claims only the studying in the app where classes are held outside it", () => {
    expect(card("days", { activity: "app" })?.title).toBe("days you studied in the app");
    expect(card("dots", { activity: "app" })?.title).toBe("Every dot is a day you studied in the app");
    expect(card("month", { activity: "app" })?.text).toBe("You studied in the app on 7 days.");
    expect(picture({ activity: "app" }).line).toBe("23 days of study in the app with Green School");
  });

  it("tells a first step in three screens, with no numbers", () => {
    const step = { kind: "short", first_day: "2026-10-04", first_step: { type: "test", name: "Scholarship Test" } } as const;
    const short = cards(step);
    expect(short.map((each) => each.key)).toEqual(["opening", "effort", "closing"]);
    expect(short[0]?.text).toBe("On 4 October, you took a test: Scholarship Test.");
    expect(short[1]?.title).toBe("You sat down and did it");
    expect(short.some((each) => each.number || each.dotsHeight)).toBe(false);
    const lesson = { ...step, first_step: { type: "class" } } as const;
    expect(card("opening", lesson)?.text).toBe("On 4 October, you came to a live class.");
    expect(card("opening", { ...lesson, activity: "dance" })?.text).toBe("On 4 October, you came to class.");
    expect(card("effort", { ...lesson, activity: "dance" })?.title).toBe("You got up and danced");
  });

  it("does without a name when the record has none", () => {
    expect(card("opening", { first_name: null })?.title).toBe("This was your 2026");
    expect(card("opening", { first_name: null, kind: "short" })?.title).toBe("You took the first step");
  });

  it("closes with the institute's own words when it wrote some", () => {
    expect(card("closing")?.text).toBe("Thank you for learning with us in 2026.");
    expect(card("closing", {}, "Proud of you.")?.text).toBe("Proud of you.");
  });
});

describe("pictureText", () => {
  it("says whose year it was, and what of it was counted", () => {
    expect(picture()).toEqual({ title: "Asha's 2026", line: "23 days of learning with Green School" });
    expect(picture(dancer).line).toBe("23 days of dance with Green School since June");
    expect(picture({ first_name: null }).title).toBe("My 2026");
  });

  it("names the first step", () => {
    expect(picture({ kind: "short", first_step: { type: "test" } }).line).toBe("I took a test with Green School");
    expect(picture({ kind: "short", first_step: { type: "lesson" } }).line).toBe("I started with Green School");
  });
});
