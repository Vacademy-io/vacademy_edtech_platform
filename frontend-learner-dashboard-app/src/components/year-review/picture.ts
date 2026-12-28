import { monthInitial } from "./cards";
import type { YearStoryTheme } from "./year-review";

const WIDTH = 1080;
const HEIGHT = 1350;
const LEFT = 80;
const LOGO_HEIGHT = 120;
const COLUMN = 76;

export interface PictureText {
  title: string;
  line: string;
}

/**
 * Fetched as a file of its own rather than reused from the page: a canvas that drew the page's
 * cross-site <img> could not be saved. Null when that is refused; the name is written instead.
 */
async function loadLogo(url: string): Promise<HTMLImageElement | null> {
  if (!url) return null;
  let address = "";
  try {
    const response = await fetch(url, { cache: "reload" });
    if (!response.ok) return null;
    address = URL.createObjectURL(await response.blob());
    const image = new Image();
    image.src = address;
    await image.decode();
    return image.naturalWidth > 0 ? image : null;
  } catch {
    return null;
  } finally {
    // The decoded picture stays with the image.
    if (address) URL.revokeObjectURL(address);
  }
}

/** The learner's year as one picture to keep or share: logo, name, days and the dots. */
export async function drawPicture(
  theme: YearStoryTheme,
  logoUrl: string,
  text: PictureText,
  months: number[],
  fontFamily: string,
): Promise<Blob> {
  const logo = await loadLogo(logoUrl);
  await document.fonts?.ready;
  const canvas = document.createElement("canvas");
  canvas.width = WIDTH;
  canvas.height = HEIGHT;
  const pen = canvas.getContext("2d");
  if (!pen) throw new Error("No canvas on this device");

  pen.fillStyle = theme.bg;
  pen.fillRect(0, 0, WIDTH, HEIGHT);

  if (logo) {
    const width = Math.min(600, (logo.naturalWidth / logo.naturalHeight) * LOGO_HEIGHT);
    const height = (logo.naturalHeight / logo.naturalWidth) * width;
    if (!theme.logo_bare) {
      pen.fillStyle = "white";
      pen.fillRect(LEFT, LEFT, width + 24, height + 24);
    }
    pen.drawImage(logo, LEFT + 12, LEFT + 12, width, height);
  } else {
    pen.fillStyle = theme.fg;
    pen.font = `600 44px ${fontFamily}`;
    pen.fillText(theme.name, LEFT, LEFT + 60, WIDTH - 2 * LEFT);
  }

  pen.fillStyle = theme.fg;
  pen.font = `700 84px ${fontFamily}`;
  pen.fillText(text.title, LEFT, 340, WIDTH - 2 * LEFT);
  pen.font = `500 44px ${fontFamily}`;
  pen.fillText(text.line, LEFT, 410, WIDTH - 2 * LEFT);

  const step = Math.min(30, 700 / Math.max(1, ...months));
  const radius = Math.min(11, step * 0.4);
  pen.fillStyle = theme.dot;
  months.forEach((days, month) => {
    for (let day = 0; day < days; day++) {
      pen.beginPath();
      pen.arc(LEFT + 40 + month * COLUMN, 1190 - day * step, radius, 0, 2 * Math.PI);
      pen.fill();
    }
  });
  pen.fillStyle = theme.fg;
  pen.font = `500 30px ${fontFamily}`;
  pen.textAlign = "center";
  months.forEach((_, month) => pen.fillText(monthInitial(month), LEFT + 40 + month * COLUMN, 1250));

  return new Promise((resolve, reject) =>
    canvas.toBlob((blob) => (blob ? resolve(blob) : reject(new Error("The picture is empty"))), "image/png"),
  );
}
