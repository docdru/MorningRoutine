/** The server's answers (server/src/morningserver/routes) and how to ask for them. */

export interface Question {
  id: string;
  icon: string;
  atMinute: number;
  text: string;
  enabled: boolean;
  minutesBefore: number;
  weekdays: number[];
}

export interface Step {
  id: string;
  icon: string;
  enabled: boolean;
  checkBackAfter: number;
  weekdays: number[];
  label: string;
  minutes: number;
  reminders: number;
  color: string;
  questions: Question[];
}

/** A routine for another time of the day, or a checklist. Only the watch has them. */
export interface Extra {
  id: string;
  name: string;
  kind: "routine" | "checklist";
  enabled: boolean;
  weekdays: number[];
  onDaysOff: boolean;
  start: number;
  end: number;
  remindEvery: number;
  steps: Step[];
}

export interface DateRange {
  from: string;
  to: string;
  name: string;
  enabled: boolean;
}

export interface OneOff {
  date: string;
  kind: "skip" | "on" | "leave";
  wake: number | null;
  leave: number | null;
}

export type VoiceLanguage = "en" | "de" | "gsw" | "el";

/** Times are minutes after midnight, dates yyyy-MM-dd, weekdays 1 = Monday to 7 = Sunday. */
export interface Routine {
  week: Record<number, { enabled: boolean; wake: number; leave: number }>;
  steps: Step[];
  oneOffs: OneOff[];
  municipality: string;
  holidaysEnabled: boolean;
  publicHolidaysEnabled: boolean;
  schoolHolidays: DateRange[];
  wakeSceneMinutes: number;
  voiceLanguages: VoiceLanguage[];
  mixLanguages: boolean;
  checkBackRepeatMinutes: number;
  questions: Question[];
  extras: Extra[];
  reminderSpacing: "log" | "even";
  clockStyle: "slices" | "timer";
  checkBackMaxRepeats: number;
  starGoal: number;
  treatIcon: string;
  lateMaxMinutes: number;
}

export interface Day {
  date: string;
  off: "" | "weekday" | "skipped" | "school" | "public";
  off_name: string;
  wake: number | null;
  leave: number | null;
  steps: { id: string; color: string; start: number; end: number }[];
  questions: { icon: string; at: number }[];
}

export interface Device {
  id: number;
  name: string;
  app_version: string;
  paired_at: string;
  last_seen_at: string | null;
}

export interface Child {
  id: number;
  name: string;
  version: number;
  routine: Routine;
  days: Day[];
  stars: number;
  streak: number;
  best: number;
  mornings: { date: string; star: boolean; finished_at: number | null; source: string }[];
  extra_stars: { date: string; name: string; start: number; finished_at: number | null }[];
  devices: Device[];
  watch_seen_at: string | null;
  watch_current: boolean;
}

export interface ChildRef {
  id: number;
  name: string;
}

export interface Me {
  username: string;
  csrf_token: string;
  locale: "en" | "de" | "el" | null;
  version: string;
}

export class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly reason: string,
  ) {
    super(reason);
  }
}

let csrf = "";

async function call<T>(method: string, path: string, body?: unknown): Promise<T> {
  const headers: Record<string, string> = {};
  if (method !== "GET") headers["X-CSRF-Token"] = csrf;
  const file = body instanceof Blob;
  if (body !== undefined && !file) headers["Content-Type"] = "application/json";
  let response: Response;
  try {
    response = await fetch(`/api/admin${path}`, {
      method,
      headers,
      body: file ? body : body === undefined ? undefined : JSON.stringify(body),
    });
  } catch {
    throw new ApiError(0, "offline");
  }
  if (response.status === 204) return undefined as T;
  const answer: unknown = await response.json().catch(() => ({}));
  if (!response.ok) {
    const reason = (answer as { reason?: unknown }).reason;
    throw new ApiError(response.status, typeof reason === "string" ? reason : "failed");
  }
  return answer as T;
}

function signedIn(me: Me): Me {
  csrf = me.csrf_token;
  return me;
}

const child = (id: number) => `/children/${id}`;

export const api = {
  auth: () => call<{ password: boolean; sso_label: string | null }>("GET", "/auth"),
  me: () => call<Me>("GET", "/me").then(signedIn),
  login: (username: string, password: string) =>
    call<Me>("POST", "/login", { username, password }).then(signedIn),
  logout: () => call<void>("POST", "/logout"),
  setLocale: (locale: Me["locale"]) => call<Me>("PATCH", "/me", { locale }),
  children: () => call<ChildRef[]>("GET", "/children"),
  addChild: (name: string) => call<Child>("POST", "/children", { name }),
  child: (id: number) => call<Child>("GET", child(id)),
  rename: (id: number, name: string) => call<Child>("PATCH", child(id), { name }),
  deleteChild: (id: number) => call<void>("DELETE", child(id)),
  saveRoutine: (id: number, version: number, routine: Routine) =>
    call<Child>("PUT", `${child(id)}/routine`, { version, routine }),
  downloadHolidays: (id: number) =>
    call<{ found: number; child: Child }>("POST", `${child(id)}/holidays/download`),
  uploadHolidays: (id: number, file: Blob) =>
    call<{ found: number; child: Child }>("PUT", `${child(id)}/holidays/file`, file),
  giveStars: (id: number, stars: number) => call<Child>("POST", `${child(id)}/stars`, { stars }),
  resetStars: (id: number) => call<Child>("DELETE", `${child(id)}/stars`),
  pairing: (id: number) =>
    call<{ code: string; expires_at: string }>("POST", `${child(id)}/pairing`),
  removeDevice: (id: number, device: number) =>
    call<Child>("DELETE", `${child(id)}/devices/${device}`),
};
