/**
 * Whether a line is weak, for telling a person about it: a moment of trouble
 * is not worth a word, and the word does not come and go with every wobble.
 */
export const WEAK_AFTER_MS = 6_000;
export const WELL_AFTER_MS = 12_000;

export class LineWatch {
  weak = false;
  private poor = false;
  private since = 0;

  /** What the room says now. */
  hear(poor: boolean, now: number): void {
    if (poor === this.poor) return;
    this.poor = poor;
    this.since = now;
  }

  /** Call now and then: true while the line is to be called weak. */
  look(now: number): boolean {
    if (this.poor !== this.weak && now - this.since >= (this.poor ? WEAK_AFTER_MS : WELL_AFTER_MS)) this.weak = this.poor;
    return this.weak;
  }

  forget(): void {
    this.weak = false;
    this.poor = false;
  }
}
