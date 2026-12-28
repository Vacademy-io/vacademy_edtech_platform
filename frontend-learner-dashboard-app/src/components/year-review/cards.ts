import type { TFunction } from "i18next";
import type { YearReview } from "./year-review";

/** One screen of the story. What is absent is not drawn. */
export interface StoryCard {
  key: "opening" | "days" | "dots" | "counts" | "years" | "month" | "weeks" | "weekday" | "effort" | "closing";
  /** A number big enough to fill the screen. */
  number?: string;
  title: string;
  text?: string;
  rows?: { value: string; label: string }[];
  weeks?: number;
  /** Draws the dots of the year, this tall in px at most. */
  dotsHeight?: number;
  /** Months (0-11) to light up among the dots. */
  highlight?: number[];
  signature?: string;
}

/** A run of weeks worth a screen of its own. */
const MIN_WEEKS = 4;
const MAX_TIED_MONTHS = 2;
/** Fewer active days than this are shown as dots, but not held up as a number. */
const MIN_DAYS_TO_COUNT = 10;

/** The texts are in English only, so the dates in them are too; ours say "18 May", not "May 18". */
const LOCALE = "en-IN";

const number = (value: number) => new Intl.NumberFormat(LOCALE).format(value);

/** "2026-05-18" as that calendar day, whatever the time zone of the device. */
function calendarDay(value: string): Date {
  const [year, month, day] = value.split("-").map(Number);
  return new Date(year!, month! - 1, day);
}

export const monthName = (month: number) =>
  new Intl.DateTimeFormat(LOCALE, { month: "long" }).format(new Date(2026, month, 1));

export const monthInitial = (month: number) =>
  new Intl.DateTimeFormat(LOCALE, { month: "narrow" }).format(new Date(2026, month, 1));

/** 4 January 2026 was a Sunday. */
const weekdayName = (weekday: number) =>
  new Intl.DateTimeFormat(LOCALE, { weekday: "long" }).format(new Date(2026, 0, 4 + weekday));

const dayAndMonth = (value: string) =>
  new Intl.DateTimeFormat(LOCALE, { day: "numeric", month: "long" }).format(calendarDay(value));

/** The months with the most active days; none when too many tie to call one the best. */
export function bestMonths(months: number[]): number[] {
  const most = Math.max(0, ...months);
  const best = months.flatMap((days, month) => (most > 0 && days === most ? [month] : []));
  return best.length <= MAX_TIED_MONTHS ? best : [];
}

function partOfDay(hour: number): "morning" | "afternoon" | "evening" | "night" {
  if (hour >= 4 && hour < 12) return "morning";
  if (hour >= 12 && hour < 17) return "afternoon";
  return hour >= 17 && hour < 21 ? "evening" : "night";
}

/**
 * The month the institute's records begin, for a learner who was there before them: what they
 * did earlier is not counted. Undefined for everyone else.
 */
function countedFrom({ story, year }: YearReview): string | undefined {
  const month = story.records_from_month;
  if (!month) return undefined;
  const nextMonth = new Date(year, month, 1);
  const joinedLater = story.member_since && calendarDay(story.member_since) >= nextMonth;
  return joinedLater ? undefined : monthName(month - 1);
}

/** The screens of a learner's year, in order. `t` is bound to the yearReview namespace. */
export function storyCards(review: YearReview, t: TFunction<"yearReview">): StoryCard[] {
  const { story, theme, year } = review;
  const school = theme.name;
  const context = story.activity ?? undefined;
  const closing: StoryCard = {
    key: "closing",
    title: t("closing.title", { year: String(year + 1) }),
    text: review.closing_message || t("closing.text", { year: String(year) }),
    signature: t("closing.signature", { school }),
  };

  if (story.kind === "short") {
    const step = story.first_step;
    const date = story.first_day ? dayAndMonth(story.first_day) : "";
    return [
      {
        key: "opening",
        title: story.first_name ? t("short.title", { name: story.first_name }) : t("short.titleNoName"),
        text: step && date
          ? t(step.name ? `short.${step.type}Named` : `short.${step.type}`, { date, name: step.name, context })
          : undefined,
      },
      { key: "effort", title: t("short.effortTitle", { context }), text: t("short.effortText") },
      closing,
    ];
  }

  const cards: StoryCard[] = [
    {
      key: "opening",
      title: story.first_name
        ? t("opening.title", { name: story.first_name, year: String(year) })
        : t("opening.titleNoName", { year: String(year) }),
      text: t("opening.text", { school }),
    },
  ];
  const recordsFrom = countedFrom(review);
  const start = recordsFrom
    ? t("days.recordsFrom", { month: recordsFrom })
    : story.first_day
      ? t("days.first", { date: dayAndMonth(story.first_day) })
      : undefined;
  const enoughDays = story.days >= MIN_DAYS_TO_COUNT;
  if (enoughDays) {
    cards.push({
      key: "days",
      number: number(story.days),
      title: t("days.title", { count: story.days, context }),
      text: start,
    });
  }
  cards.push({
    key: "dots",
    title: t("dots.title", { context }),
    text: enoughDays ? undefined : start,
    dotsHeight: 400,
  });

  const since = story.member_since ? calendarDay(story.member_since) : null;
  const years = since ? year - since.getFullYear() : 0;
  if (since && years >= 2) {
    const joined = t("years.joined", {
      date: new Intl.DateTimeFormat(LOCALE, { month: "long", year: "numeric" }).format(since),
    });
    const classes = story.classes && story.classes > 1 && story.teacher
      ? t(recordsFrom ? "years.classesFrom" : "years.classes", {
          count: story.classes,
          teacher: story.teacher,
          month: recordsFrom,
          year: String(year),
        })
      : "";
    cards.push({
      key: "years",
      number: number(years),
      title: t("years.title", { count: years, school }),
      text: [joined, classes].filter(Boolean).join(" "),
    });
  } else {
    // One of something is not worth a line of its own.
    const rows = (["classes", "lessons", "tests"] as const).flatMap((what) => {
      const count = story[what] ?? 0;
      return count > 1 ? [{ value: number(count), label: t(`counts.${what}`, { count, context }) }] : [];
    });
    if (rows.length > 0) cards.push({ key: "counts", title: t("counts.title"), rows });
  }

  const best = bestMonths(story.months);
  if (enoughDays && best.length > 0) {
    const days = story.months[best[0]!]!;
    cards.push({
      key: "month",
      title:
        best.length > 1
          ? t("month.titleTwo", { first: monthName(best[0]!), second: monthName(best[1]!) })
          : t("month.title", { month: monthName(best[0]!) }),
      text: t(best.length > 1 ? "month.textTwo" : "month.text", { count: days, context }),
      dotsHeight: 370,
      highlight: best,
    });
  }

  const weekday = story.weekday == null ? "" : weekdayName(story.weekday);
  const time = story.hour == null
    ? ""
    : t(`hour.${partOfDay(story.hour)}`, { hour: number(((story.hour + 11) % 12) + 1) });
  if ((story.weeks ?? 0) >= MIN_WEEKS) {
    cards.push({
      key: "weeks",
      number: number(story.weeks!),
      weeks: story.weeks!,
      title: t("weeks.title"),
      text: [
        t("weeks.text"),
        weekday && time ? t("weeks.dayAndHour", { weekday, time }) : weekday && t("weeks.day", { weekday }),
      ].filter(Boolean).join(" "),
    });
  } else if (weekday) {
    cards.push({
      key: "weekday",
      title: t("weekday.title", { weekday }),
      text: time ? t("weekday.text", { time }) : undefined,
    });
  }

  return [...cards, { ...closing, dotsHeight: 190 }];
}

function pictureLine(review: YearReview, t: TFunction<"yearReview">): string {
  const { story, theme } = review;
  const school = theme.name;
  const context = story.activity ?? undefined;
  if (story.kind === "short") return t("picture.short", { school, context: story.first_step?.type });
  if (story.days < MIN_DAYS_TO_COUNT) return t("picture.fewDays", { school, context });
  const month = countedFrom(review);
  return t(month ? "picture.daysSince" : "picture.days", { count: story.days, school, month, context });
}

/** The two lines on the saved picture. */
export function pictureText(review: YearReview, t: TFunction<"yearReview">) {
  const { story, year } = review;
  return {
    title: story.first_name
      ? t("picture.title", { name: story.first_name, year: String(year) })
      : t("picture.titleNoName", { year: String(year) }),
    line: pictureLine(review, t),
  };
}
