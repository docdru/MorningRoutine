import list from "../../server/src/morningserver/watch_icons.json";
import type { Question, Step } from "./api";
import { has, type Locale, type T } from "./i18n";

interface Icon {
  id: number;
  key: string;
  emoji: string;
  en?: string;
  de?: string;
  ui?: boolean;
  treat?: boolean;
}

const EL: Record<string, string> = {
  dressed: "Ντύσιμο",
  breakfast: "Πρωινό",
  teeth: "Δόντια",
  snack: "Κολατσιό",
  shoes: "Παπούτσια",
  door: "Πόρτα",
  swim: "Κολύμπι",
  bag: "Τσάντα",
  jacket: "Μπουφάν",
  hat: "Καπέλο",
  gloves: "Γάντια",
  toilet: "Τουαλέτα",
  wash: "Πλύσιμο",
  water: "Νερό",
  books: "Βιβλία",
  violin: "Βιολί",
  sport: "Αθλητικά",
  hike: "Μποτάκια πεζοπορίας",
  umbrella: "Ομπρέλα",
  bread: "Ψωμί",
  milk: "Γάλα",
  medicine: "Φάρμακο",
  bed: "Στρώσιμο κρεβατιού",
  socks: "Κάλτσες",
  bike: "Ποδήλατο",
  underwear: "Εσώρουχο",
  lunchbox: "Κουτί φαγητού",
  toy: "Παιχνίδι",
  other: "Κάτι άλλο",
  shower: "Ντους",
  homework: "Διάβασμα",
  tidy: "Τακτοποίηση",
  music: "Μουσική",
  bus: "Λεωφορείο",
  pet: "Κατοικίδιο",
  sleep: "Ύπνος",
  gift: "Δώρο",
  icecream: "Παγωτό",
  movie: "Ταινία",
  game: "Επιτραπέζιο",
  pizza: "Πίτσα",
  funfair: "Λούνα παρκ",
};

const plain = (emoji: string) => emoji.replaceAll("\uFE0F", "");
const ICONS = list.icons as Icon[];
const BY_EMOJI = new Map(ICONS.map((i) => [plain(i.emoji), i]));

export const STEP_ICONS = ICONS.filter((i) => !i.ui && !i.treat).map((i) => i.emoji);
export const TREATS = ["🎁", "🍦", "🎬", "🏊", "🎲", "🍕", "🎡", "📚"];

/** The character of the icon font for an emoji; the emoji itself if the watch has no picture. */
export function glyph(emoji: string): string {
  const icon = BY_EMOJI.get(plain(emoji));
  return icon ? String.fromCharCode(0xe000 + icon.id) : emoji;
}

export function iconName(emoji: string, locale: Locale): string {
  const icon = BY_EMOJI.get(plain(emoji));
  if (!icon) return emoji;
  return (locale === "el" ? EL[icon.key] : icon[locale]) ?? icon.en ?? emoji;
}

export const LIBRARY_STEPS: Pick<Step, "id" | "icon">[] = [
  { id: "dressed", icon: "👕" },
  { id: "breakfast", icon: "🥣" },
  { id: "teeth", icon: "🪥" },
  { id: "znueni", icon: "🍎" },
  { id: "shoes", icon: "👟" },
  { id: "swim", icon: "🏊" },
];

export const LIBRARY_QUESTIONS: Pick<Question, "id" | "icon">[] = [
  { id: "underwear", icon: "🩲" },
  { id: "snackbox", icon: "🍱" },
  { id: "bag", icon: "🎒" },
];

/** Steps and questions of the library have a fixed name, because the tablet has recordings. */
export function stepName(step: Pick<Step, "id" | "icon" | "label">, t: T, locale: Locale): string {
  const key = `step_${step.id}`;
  return has(key) ? t(key) : step.label || iconName(step.icon, locale);
}

export function questionName(q: Pick<Question, "id" | "icon" | "text">, t: T, locale: Locale) {
  const key = `q_${q.id}`;
  return has(key) ? t(key) : q.text || `${iconName(q.icon, locale)}?`;
}

export const COLORS = [
  "FFB79CF0",
  "FFF59A4A",
  "FF6DB3F2",
  "FF8BD16A",
  "FF4CC9B0",
  "FFF2766B",
  "FFF48FB1",
  "FFF5C542",
];
export const WAKE_COLOR = "#f5c542";

export const css = (argb: string) => `#${argb.slice(2)}`;
export const colorOf = (step: Step, index: number) => step.color || COLORS[index % COLORS.length];
