import type { ReactNode } from "react";
import { useState } from "react";
import type { Day, Routine, Step } from "./api";
import { clockText, useText, weekdayText } from "./i18n";
import { colorOf, css, glyph, stepName, WAKE_COLOR } from "./icons";

export function Glyph({ emoji }: { emoji: string }) {
  return (
    <i className="glyph" aria-hidden="true">
      {glyph(emoji)}
    </i>
  );
}

export function Tile({ emoji, color }: { emoji: string; color?: string }) {
  return (
    <span className="tile" style={{ background: color }}>
      <Glyph emoji={emoji} />
    </span>
  );
}

export function Card({ title, children }: { title?: ReactNode; children: ReactNode }) {
  return (
    <section className="card">
      {title && <h2>{title}</h2>}
      {children}
    </section>
  );
}

export function Chip(p: { on: boolean; onClick: () => void; children: ReactNode }) {
  return (
    <button type="button" className="chip" aria-pressed={p.on} onClick={p.onClick}>
      {p.children}
    </button>
  );
}

export function Check(p: { on: boolean; onChange: (on: boolean) => void; children: ReactNode }) {
  return (
    <label className="row">
      <input type="checkbox" checked={p.on} onChange={(e) => p.onChange(e.target.checked)} />
      <span>{p.children}</span>
    </label>
  );
}

export function Stepper(p: {
  label: string;
  value: number;
  min: number;
  max: number;
  unit?: string;
  onChange: (value: number) => void;
}) {
  const { t } = useText();
  return (
    <span className="num" role="group" aria-label={p.label}>
      <button
        type="button"
        aria-label={`${p.label}: ${t("less")}`}
        disabled={p.value <= p.min}
        onClick={() => p.onChange(p.value - 1)}
      >
        –
      </button>
      <b>
        {p.value}
        {p.unit}
      </b>
      <button
        type="button"
        aria-label={`${p.label}: ${t("more")}`}
        disabled={p.value >= p.max}
        onClick={() => p.onChange(p.value + 1)}
      >
        +
      </button>
    </span>
  );
}

export function StepperRow(p: Parameters<typeof Stepper>[0]) {
  return (
    <div className="row line">
      <span className="grow">{p.label}</span>
      <Stepper {...p} />
    </div>
  );
}

/** Saves when the field is left or on Enter, so that half-typed text isn't saved. */
export function TextField(p: {
  label: string;
  value: string;
  placeholder?: string;
  hint?: string;
  maxLength?: number;
  onSave: (value: string) => void;
}) {
  const [draft, setDraft] = useState<string | null>(null);
  const save = () => {
    if (draft !== null && draft.trim() !== p.value) p.onSave(draft.trim());
    setDraft(null);
  };
  return (
    <label className="field">
      {p.label}
      <input
        value={draft ?? p.value}
        placeholder={p.placeholder}
        maxLength={p.maxLength ?? 80}
        onChange={(e) => setDraft(e.target.value)}
        onBlur={save}
        onKeyDown={(e) => e.key === "Enter" && e.currentTarget.blur()}
      />
      {p.hint && <span className="muted">{p.hint}</span>}
    </label>
  );
}

export function minutesOf(time: string): number | null {
  const m = /^(\d\d):(\d\d)/.exec(time);
  return m ? Number(m[1]) * 60 + Number(m[2]) : null;
}

export function TimeField(p: {
  label: string;
  value: number;
  disabled?: boolean;
  onSave: (value: number) => void;
}) {
  const [draft, setDraft] = useState<string | null>(null);
  return (
    <input
      type="time"
      aria-label={p.label}
      value={draft ?? clockText(p.value)}
      disabled={p.disabled}
      onChange={(e) => setDraft(e.target.value)}
      onBlur={() => {
        const minutes = minutesOf(draft ?? "");
        if (minutes !== null && minutes !== p.value) p.onSave(minutes);
        setDraft(null);
      }}
      onKeyDown={(e) => e.key === "Enter" && e.currentTarget.blur()}
    />
  );
}

export function Weekdays(p: { days: number[]; onChange: (days: number[]) => void }) {
  const { t, locale } = useText();
  const flip = (d: number) =>
    p.onChange(p.days.includes(d) ? p.days.filter((x) => x !== d) : [...p.days, d].sort());
  return (
    <div className="pick">
      <Chip on={p.days.length === 0} onClick={() => p.onChange([])}>
        {t("everyDay")}
      </Chip>
      {[1, 2, 3, 4, 5, 6, 7].map((d) => (
        <Chip key={d} on={p.days.includes(d)} onClick={() => flip(d)}>
          {weekdayText(locale, d, "short")}
        </Chip>
      ))}
    </div>
  );
}

/** Where the reminders fall in a step, as fractions of it: Planner.reminderFractions on the tablet. */
export function reminderFractions(count: number, spacing: Routine["reminderSpacing"]): number[] {
  return Array.from({ length: count }, (_, k) =>
    spacing === "even" ? (k + 1) / (count + 1) : 1 - 0.5 ** (k + 1),
  );
}

/** One morning as a row of coloured slices. With onSelect they can be tapped and show more. */
export function Bar(p: {
  day: Day;
  routine: Routine;
  selected?: string;
  onSelect?: (step: string) => void;
}) {
  const { t, locale } = useText();
  if (p.day.wake === null || p.day.leave === null) return null;
  const first = p.day.steps[0]?.start ?? p.day.leave;
  const wake = first - p.day.wake;
  const slice = (step: Step, index: number, minutes: number) => {
    const style = { flex: `${minutes} 1 0`, background: css(colorOf(step, index)) };
    const text = (
      <>
        <Glyph emoji={step.icon} />
        {minutes > 3 && `${minutes}'`}
      </>
    );
    if (!p.onSelect)
      return (
        <span key={step.id} style={style}>
          {text}
        </span>
      );
    return (
      <button
        type="button"
        key={step.id}
        style={style}
        aria-pressed={step.id === p.selected}
        aria-label={`${stepName(step, t, locale)}, ${minutes} min`}
        onClick={() => p.onSelect?.(step.id)}
      >
        {text}
        {reminderFractions(step.reminders, p.routine.reminderSpacing).map((f) => (
          <u key={f} style={{ left: `${f * 100}%` }} />
        ))}
        {step.questions.map((q) => (
          <s key={q.id} style={{ left: `${Math.min(q.atMinute / step.minutes, 0.9) * 100}%` }} />
        ))}
      </button>
    );
  };
  return (
    <div className={p.onSelect ? "bar" : "bar low"}>
      {wake > 0 && (
        <span style={{ flex: `${wake} 1 0`, background: WAKE_COLOR }}>
          <Glyph emoji="☀️" />
          {wake > 3 && `${wake}'`}
        </span>
      )}
      {p.day.steps.map((s) => {
        const index = p.routine.steps.findIndex((x) => x.id === s.id);
        const step = p.routine.steps[index];
        return step && s.end > s.start ? slice(step, index, s.end - s.start) : null;
      })}
    </div>
  );
}
