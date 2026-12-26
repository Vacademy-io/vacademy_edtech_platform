/** A PDF of empty white 16:9 pages: uploaded as a presentation, it is a whiteboard. */

export const BLANK_PAGES = 30;
const WIDTH = 960;
const HEIGHT = 540;

/** Plain ASCII, so string offsets are byte offsets (the xref table needs them). */
export const blankPdf = (pages: number): string => {
  const paint = `1 g 0 0 ${WIDTH} ${HEIGHT} re f`;
  // 1 = catalog, 2 = page tree, 3 = the white fill shared by every page, 4+ = pages.
  const kids = Array.from({ length: pages }, (_, i) => `${i + 4} 0 R`).join(" ");
  const page = `<< /Type /Page /Parent 2 0 R /MediaBox [0 0 ${WIDTH} ${HEIGHT}] /Resources << >> /Contents 3 0 R >>`;
  const objects = [
    "<< /Type /Catalog /Pages 2 0 R >>",
    `<< /Type /Pages /Kids [${kids}] /Count ${pages} >>`,
    `<< /Length ${paint.length} >>\nstream\n${paint}\nendstream`,
    ...Array.from({ length: pages }, () => page),
  ];

  let out = "%PDF-1.4\n";
  const offsets = objects.map((body, i) => {
    const offset = out.length;
    out += `${i + 1} 0 obj\n${body}\nendobj\n`;
    return offset;
  });
  const xref = out.length;
  out += `xref\n0 ${objects.length + 1}\n0000000000 65535 f \n`;
  out += offsets.map((offset) => `${String(offset).padStart(10, "0")} 00000 n \n`).join("");
  out += `trailer\n<< /Size ${objects.length + 1} /Root 1 0 R >>\nstartxref\n${xref}\n%%EOF\n`;
  return out;
};

/** "Whiteboard.pdf", then "Whiteboard 2.pdf"…, so each one can be told apart in the list. */
export const whiteboardName = (existing: readonly string[]): string => {
  const taken = new Set(existing.map((name) => name.trim()));
  let name = "Whiteboard.pdf";
  for (let n = 2; taken.has(name); n += 1) name = `Whiteboard ${n}.pdf`;
  return name;
};
