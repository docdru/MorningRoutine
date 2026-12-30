import { act, cleanup, render, screen } from "@testing-library/react";
import { afterEach, beforeEach, expect, test, vi } from "vitest";
import type { Child, Extra, Routine } from "./api";
import { leaveOnce } from "./CalendarTab";
import { startOf } from "./ExtraTab";
import { clockText, texts } from "./i18n";
import { glyph, iconName, LIBRARY_QUESTIONS, LIBRARY_STEPS, STEP_ICONS, TREATS } from "./icons";
import { Saver } from "./saver";
import { reminderFractions } from "./ui";
import { Watch } from "./Watch";

const placeholders = (text: string) => [...text.matchAll(/\{\w+\}/g)].map((m) => m[0]).sort();

test("every language has the same placeholders", () => {
  for (const other of [texts.de, texts.el])
    for (const [key, text] of Object.entries(texts.en))
      expect([key, placeholders(other[key as keyof typeof other])]).toEqual([key, placeholders(text)]);
});

test("the watch has every picture that can be chosen, with a name in every language", () => {
  const own = [...LIBRARY_STEPS, ...LIBRARY_QUESTIONS].map((x) => x.icon);
  for (const icon of [...STEP_ICONS, ...TREATS, ...own, "☀️"]) expect(glyph(icon)).not.toBe(icon);
  for (const icon of [...STEP_ICONS, ...TREATS])
    expect(iconName(icon, "el")).toMatch(/^[\u0370-\u03FF\u1F00-\u1FFF]/);
});

test("small helpers", () => {
  expect(clockText(425)).toBe("07:05");
  expect(reminderFractions(3, "log")).toEqual([0.5, 0.75, 0.875]);
  expect(reminderFractions(1, "even")).toEqual([0.5]);
});

test("another leave time keeps a day on that was turned on once", () => {
  const on = { date: "2027-01-09", kind: "on" as const, wake: 480, leave: 540 };
  expect(leaveOnce([on], "2027-01-09", 550)).toEqual({ kind: "on", wake: 480, leave: 550 });
  expect(leaveOnce([on], "2027-01-11", 460)).toEqual({ kind: "leave", wake: null, leave: 460 });
});

test("the watch shows only what is left of the routine", () => {
  const steps = [
    { color: "#111111", start: 425, end: 440 },
    { color: "#222222", start: 440, end: 470 },
  ];
  render(<Watch now={445} ring={{ wake: 420, leave: 470, steps }} label="watch" />);
  const paths = [...screen.getByRole("img").querySelectorAll("path")];
  expect(paths.map((p) => p.getAttribute("fill"))).toEqual(["#222222"]);
  cleanup();
});

test("other routines end at their end time, checklists are equal parts of the ring", () => {
  const steps = [{ minutes: 10 }, { minutes: 5 }] as Extra["steps"];
  const evening = { kind: "routine", start: 0, end: 1170, steps } as Extra;
  expect(startOf(evening)).toBe(1155);
  expect(startOf({ ...evening, kind: "checklist", start: 960 })).toBe(960);
  const parts = [
    { color: "#111111", start: 0, end: 30 },
    { color: "#222222", start: 30, end: 60 },
  ];
  render(<Watch now={960} ring={{ wake: 0, leave: 60, steps: parts, checklist: true }} label="list" />);
  expect(screen.getByRole("img").querySelectorAll("path")).toHaveLength(2);
  cleanup();
});

// ---- Saving ----------------------------------------------------------------------------------

const child = (version: number, starGoal: number) =>
  ({ id: 1, name: "Alice", version, routine: { starGoal } as Routine }) as Child;
const goal = (n: number) => (r: Routine) => void (r.starGoal = n);

let requests: { method: string; body: { version: number; routine: Routine } }[];
let answers: ((body: { version: number; routine: Routine }) => Response | Promise<Response>)[];
const json = (value: unknown, status = 200) => Response.json(value, { status });

beforeEach(() => {
  vi.useFakeTimers();
  requests = [];
  answers = [];
  vi.stubGlobal("fetch", (_: string, init: RequestInit) => {
    const body = init.body ? JSON.parse(String(init.body)) : undefined;
    requests.push({ method: init.method ?? "GET", body });
    const answer = answers.shift();
    if (!answer) throw new Error("unexpected request");
    return Promise.resolve().then(() => answer(body));
  });
});
afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

async function loaded() {
  const errors: string[] = [];
  const saver = new Saver(1, (e) => errors.push(e), () => undefined);
  answers.push(() => json(child(3, 5)));
  await saver.load();
  return { saver, errors };
}
const save = (b: { version: number; routine: Routine }) => json(child(b.version + 1, b.routine.starGoal));

test("quick taps are saved once", async () => {
  const { saver } = await loaded();
  answers.push(save);
  saver.edit(goal(6));
  saver.edit(goal(7));
  expect(saver.child?.routine.starGoal).toBe(7);
  await act(() => vi.advanceTimersByTimeAsync(500));
  expect(requests.slice(1).map((r) => [r.body.version, r.body.routine.starGoal])).toEqual([[3, 7]]);
  expect([saver.child?.version, saver.saving]).toEqual([4, false]);
});

test("a tap during saving is kept and saved on top", async () => {
  const { saver } = await loaded();
  let finish = () => {};
  answers.push(async (b) => {
    await new Promise<void>((r) => (finish = r));
    return save(b);
  }, save);
  saver.edit(goal(6));
  await vi.advanceTimersByTimeAsync(500);
  saver.edit(goal(8));
  finish();
  await vi.advanceTimersByTimeAsync(500);
  expect(requests.slice(1).map((r) => [r.body.version, r.body.routine.starGoal])).toEqual([
    [3, 6],
    [4, 8],
  ]);
  expect(saver.child?.routine.starGoal).toBe(8);
});

test("offline: said once, tried again, nothing lost", async () => {
  const { saver, errors } = await loaded();
  answers.push(() => {
    throw new TypeError("network");
  }, save);
  saver.edit(goal(9));
  await vi.advanceTimersByTimeAsync(500);
  expect([errors, saver.saving, saver.child?.routine.starGoal]).toEqual([["offline"], true, 9]);
  await vi.advanceTimersByTimeAsync(5000);
  expect([saver.child?.version, saver.saving]).toEqual([4, false]);
});

test("changed elsewhere: loads the other version", async () => {
  const { saver, errors } = await loaded();
  answers.push(
    () => json({ reason: "changed_elsewhere" }, 409),
    () => json(child(9, 2)),
  );
  saver.edit(goal(9));
  await vi.advanceTimersByTimeAsync(500);
  expect(errors).toEqual(["changed_elsewhere"]);
  expect([saver.child?.version, saver.child?.routine.starGoal]).toEqual([9, 2]);
});

test("other actions wait for the edits", async () => {
  const { saver } = await loaded();
  answers.push(save);
  saver.edit(goal(6));
  const answer = await saver.act(
    () => Promise.resolve({ ...child(saver.child?.version ?? 0, 6), stars: 1 }),
    (c) => c,
  );
  expect(answer?.version).toBe(4);
  expect(saver.child?.stars).toBe(1);
});
