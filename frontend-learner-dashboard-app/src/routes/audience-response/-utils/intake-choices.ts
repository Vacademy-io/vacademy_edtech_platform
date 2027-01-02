/** What this form offers to join, when its lead list asks. */
export interface IntakeChoices {
  intake_name: string | null;
  max_choices: number;
  programmes: Array<{ id: string; package_name: string | null; level_name: string | null }>;
}

/** "CBSE · Class 6". A course without levels carries one called "DEFAULT", which is never shown. */
export const programmeName = (p: Omit<IntakeChoices["programmes"][number], "id"> & { id?: string }): string => {
  const level = p.level_name?.trim();
  return [p.package_name?.trim(), level && !/^default$/i.test(level) ? level : ""]
    .filter(Boolean)
    .join(" · ");
};

/**
 * The picks after changing one of them. Clearing a pick moves the later ones up, and a value picked
 * twice keeps only its new place.
 */
export const changeChoice = (picked: string[], at: number, id: string): string[] => {
  const next = picked.map((p, i) => (i === at ? id : p === id ? "" : p));
  if (at >= picked.length) next.push(id);
  return next.filter(Boolean);
};
