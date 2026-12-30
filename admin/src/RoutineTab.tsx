import type { ReactNode } from "react";
import type { Child, Question, Routine, Step } from "./api";
import { clockText, parseDay, useText, weekdayText } from "./i18n";
import {
  COLORS,
  colorOf,
  css,
  iconName,
  LIBRARY_QUESTIONS,
  LIBRARY_STEPS,
  questionName,
  STEP_ICONS,
  stepName,
  WAKE_COLOR,
} from "./icons";
import { Bar, Card, Check, Chip, Glyph, reminderFractions, Stepper, TextField, Tile, Weekdays } from "./ui";
import type { Edit } from "./useChild";

/** Colours by position become fixed ones, so that adding or moving a step doesn't change others. */
const keepColors = (r: Routine) => r.steps.forEach((s, i) => (s.color = colorOf(s, i)));

export const newId = () => `custom-${Date.now()}`;

/** The next day that shows the selected step, or the next routine day. */
export function sampleDay(child: Child, selected: string) {
  const days = child.days.filter((d) => d.steps.length > 0);
  return days.find((d) => d.steps.some((s) => s.id === selected && s.end > s.start)) ?? days[0];
}

export function RoutineTab(p: {
  child: Child;
  edit: Edit;
  selected: string;
  select: (step: string) => void;
}) {
  const { t, locale } = useText();
  const { routine } = p.child;
  const day = sampleDay(p.child, p.selected);
  const index = Math.max(0, routine.steps.findIndex((s) => s.id === p.selected));
  const step = routine.steps[index];

  const add = (step: Pick<Step, "id" | "icon">) => {
    p.edit((r) => {
      keepColors(r);
      const near = r.steps.slice(-2).map((s) => s.color);
      const used = new Set(r.steps.map((s) => s.color));
      const color =
        COLORS.find((c) => !used.has(c)) ?? COLORS.find((c) => !near.includes(c)) ?? COLORS[0];
      const fresh = {
        ...step,
        enabled: true,
        checkBackAfter: 0,
        weekdays: [],
        label: "",
        minutes: 5,
        reminders: 0,
        color,
        questions: [],
      };
      // Before the last step, which is the way out of the door.
      r.steps.splice(Math.max(0, r.steps.length - 1), 0, fresh);
    });
    p.select(step.id);
  };

  return (
    <>
      <Card>
        <div className="row head">
          <b className="grow">
            {day && day.wake !== null && day.leave !== null
              ? t("sample", {
                  day: weekdayText(locale, parseDay(day.date).getDay() || 7, "long"),
                  wake: clockText(day.wake),
                  leave: clockText(day.leave),
                })
              : t("noDays")}
          </b>
          <span>{t("spacing")}</span>
          {(["even", "log"] as const).map((s) => (
            <Chip
              key={s}
              on={routine.reminderSpacing === s}
              onClick={() => p.edit((r) => void (r.reminderSpacing = s))}
            >
              {t(s)}
            </Chip>
          ))}
        </div>
        {day && <Bar day={day} routine={routine} selected={step?.id} onSelect={p.select} />}
        <p className="muted">{t("barHint")}</p>
      </Card>

      <div className="edit">
        <div className="steps">
          <div className="step">
            <span className="move" />
            <Tile emoji="☀️" color={WAKE_COLOR} />
            <span className="name">
              {t("wakeUp")}
              {day?.wake != null && (
                <small>{t("untilFirst", { n: (day.steps[0]?.start ?? day.wake) - day.wake })}</small>
              )}
            </span>
            <span className="muted">{t("sunrise")}</span>
            <Stepper
              label={t("sunrise")}
              value={routine.wakeSceneMinutes}
              min={0}
              max={30}
              unit="'"
              onChange={(v) => p.edit((r) => void (r.wakeSceneMinutes = v))}
            />
          </div>
          {routine.steps.map((s, i) => (
            <StepRow
              key={s.id}
              {...{ routine, step: s, index: i, edit: p.edit }}
              selected={i === index}
              select={() => p.select(s.id)}
            />
          ))}
          <p className="muted">{t("lastStep")}</p>
          <div className="pick" role="group" aria-label={t("addStep")}>
            {LIBRARY_STEPS.filter((l) => !routine.steps.some((s) => s.id === l.id)).map((l) => (
              <button type="button" key={l.id} className="chip" onClick={() => add(l)}>
                + <Glyph emoji={l.icon} /> {stepName({ ...l, label: "" }, t, locale)}
              </button>
            ))}
            <button type="button" className="primary" onClick={() => add({ id: newId(), icon: "🎒" })}>
              + {t("ownStep")}
            </button>
          </div>
        </div>
        {step && <StepEditor key={step.id} {...{ routine, step, index, edit: p.edit }} />}
      </div>

      <Card title={t("anyTime")}>
        <p className="muted">{t("anyTimeHint")}</p>
        <Questions
          list={routine.questions}
          edit={(change) => p.edit((r) => change(r.questions))}
          fresh={{ minutesBefore: 15 }}
          time={(q, put) => (
            <Stepper
              label={t("beforeLeaving")}
              value={q.minutesBefore}
              min={0}
              max={180}
              unit="'"
              onChange={(v) => put((x) => void (x.minutesBefore = v))}
            />
          )}
          weekdays
        />
      </Card>
    </>
  );
}

function StepRow(p: {
  routine: Routine;
  step: Step;
  index: number;
  selected: boolean;
  select: () => void;
  edit: Edit;
}) {
  const { t, locale } = useText();
  const { step, index } = p;
  const last = p.routine.steps.length - 1;
  const put = (change: (s: Step) => void) => p.edit((r) => change(r.steps[index]));
  const move = (by: number) =>
    p.edit((r) => {
      keepColors(r);
      const { steps } = r;
      [steps[index], steps[index + by]] = [steps[index + by], steps[index]];
    });
  const notes = [
    step.weekdays.map((d) => weekdayText(locale, d, "short")).join(" "),
    step.questions.length > 0 && t("questionCount", { n: step.questions.length }),
    !step.enabled && t("off"),
  ].filter(Boolean);
  return (
    <div className={`step${p.selected ? " sel" : ""}${step.enabled ? "" : " off"}`}>
      <span className="move">
        <button type="button" aria-label={t("up")} disabled={index === 0} onClick={() => move(-1)}>
          ▲
        </button>
        <button type="button" aria-label={t("down")} disabled={index === last} onClick={() => move(1)}>
          ▼
        </button>
      </span>
      <Tile emoji={step.icon} color={css(colorOf(step, index))} />
      <button type="button" className="name" aria-pressed={p.selected} onClick={p.select}>
        {stepName(step, t, locale)}
        <small>{notes.join(" · ")}</small>
      </button>
      <Stepper
        label={t("minutes")}
        value={step.minutes}
        min={1}
        max={60}
        unit="'"
        onChange={(v) =>
          put((s) => {
            s.minutes = v;
            for (const q of s.questions) q.atMinute = Math.min(q.atMinute, v - 1);
          })
        }
      />
      <Stepper
        label={t("reminders")}
        value={step.reminders}
        min={0}
        max={6}
        unit="×"
        onChange={(v) => put((s) => void (s.reminders = v))}
      />
    </div>
  );
}

function StepEditor(p: { routine: Routine; step: Step; index: number; edit: Edit }) {
  const { t, locale } = useText();
  const { step, index } = p;
  const put = (change: (s: Step) => void) =>
    p.edit((r) => {
      const s = r.steps.find((x) => x.id === step.id);
      if (s) change(s);
    });
  const own = !LIBRARY_STEPS.some((l) => l.id === step.id) && step.id !== "door";
  const color = css(colorOf(step, index));
  const events: [number, string][] = [
    [0, t("starts")],
    ...reminderFractions(step.reminders, p.routine.reminderSpacing).map(
      (f): [number, string] => [Number((step.minutes * f).toFixed(1)), t("reminds")],
    ),
    ...step.questions.map((q): [number, string] => [
      q.atMinute,
      t("asks", { q: questionName(q, t, locale) }),
    ]),
  ];
  if (step.checkBackAfter > 0) events.push([step.checkBackAfter, t("asks", { q: t("done") })]);
  events.sort((a, b) => a[0] - b[0]);

  return (
    <Card title={stepName(step, t, locale)}>
      {own && (
        <TextField
          label={t("name")}
          hint={t("spoken")}
          value={step.label}
          placeholder={iconName(step.icon, locale)}
          onSave={(v) => put((s) => void (s.label = v))}
        />
      )}
      <Check on={step.enabled} onChange={(v) => put((s) => void (s.enabled = v))}>
        {t("on")}
      </Check>
      <h3>{t("color")}</h3>
      <div className="pick">
        {COLORS.map((c, i) => (
          <button
            type="button"
            key={c}
            style={{ background: css(c) }}
            aria-label={`${t("color")} ${i + 1}`}
            aria-pressed={css(c) === color}
            onClick={() => put((s) => void (s.color = c))}
          />
        ))}
      </div>
      <h3>{t("picture")}</h3>
      <IconPicker value={step.icon} color={color} onPick={(icon) => put((s) => void (s.icon = icon))} />
      <h3>{t("stepQuestions")}</h3>
      <Questions
        list={step.questions}
        edit={(change) => put((s) => change(s.questions))}
        fresh={{ atMinute: Math.floor(step.minutes / 2) }}
        time={(q, change) => (
          <Stepper
            label={t("minutes")}
            value={q.atMinute}
            min={0}
            max={step.minutes - 1}
            unit="'"
            onChange={(v) => change((x) => void (x.atMinute = v))}
          />
        )}
      />
      <div className="row ask">
        <span className="grow">{t("ask")}</span>
        <Stepper
          label={t("done")}
          value={step.checkBackAfter}
          min={0}
          max={30}
          unit="'"
          onChange={(v) => put((s) => void (s.checkBackAfter = v))}
        />
      </div>
      <h3>{t("days")}</h3>
      <Weekdays days={step.weekdays} onChange={(d) => put((s) => void (s.weekdays = d))} />
      <h3>{t("whatHappens")}</h3>
      <table>
        <tbody>
          {events.map(([minute, what], i) => (
            <tr key={i}>
              <td>{minute ? t("after", { n: minute }) : t("atStart")}</td>
              <td>{what}</td>
            </tr>
          ))}
        </tbody>
      </table>
      {step.id !== "door" && (
        <button
          type="button"
          className="link danger"
          onClick={() =>
            p.edit((r) => {
              keepColors(r);
              r.steps = r.steps.filter((s) => s.id !== step.id);
            })
          }
        >
          {t("deleteStep")}
        </button>
      )}
    </Card>
  );
}

export function IconPicker(p: { value: string; color?: string; onPick: (icon: string) => void }) {
  const { locale } = useText();
  return (
    <div className="pick">
      {STEP_ICONS.map((icon) => (
        <button
          type="button"
          key={icon}
          title={iconName(icon, locale)}
          aria-label={iconName(icon, locale)}
          aria-pressed={icon === p.value}
          style={icon === p.value ? { background: p.color } : undefined}
          onClick={() => p.onPick(icon)}
        >
          <Glyph emoji={icon} />
        </button>
      ))}
    </div>
  );
}

function Questions(p: {
  list: Question[];
  edit: (change: (list: Question[]) => void) => void;
  fresh: Partial<Question>;
  time: (q: Question, put: (change: (q: Question) => void) => void) => ReactNode;
  weekdays?: boolean;
}) {
  const { t, locale } = useText();
  const add = (q: Pick<Question, "id" | "icon">) =>
    p.edit((list) => {
      const base = { atMinute: 0, minutesBefore: 0, text: "", enabled: true, weekdays: [] };
      list.push({ ...base, ...q, ...p.fresh });
    });
  return (
    <>
      {p.list.map((q) => {
        const put = (change: (q: Question) => void) =>
          p.edit((list) => {
            const mine = list.find((x) => x.id === q.id);
            if (mine) change(mine);
          });
        const own = !LIBRARY_QUESTIONS.some((l) => l.id === q.id);
        return (
          <div key={q.id} className="line">
            <div className="row">
              <Tile emoji={q.icon} />
              <span className="grow">{questionName(q, t, locale)}</span>
              {p.time(q, put)}
              <button
                type="button"
                className="link"
                aria-label={`${t("remove")}: ${questionName(q, t, locale)}`}
                onClick={() =>
                  p.edit((list) => void list.splice(list.findIndex((x) => x.id === q.id), 1))
                }
              >
                ✕
              </button>
            </div>
            {own && (
              <details open={q.text === ""}>
                <summary>
                  {t("questionText")}, {t("picture")}
                </summary>
                <TextField
                  label={t("questionText")}
                  hint={t("spoken")}
                  value={q.text}
                  onSave={(v) => put((x) => void (x.text = v))}
                />
                <IconPicker value={q.icon} onPick={(icon) => put((x) => void (x.icon = icon))} />
              </details>
            )}
            {p.weekdays && (
              <Weekdays days={q.weekdays} onChange={(d) => put((x) => void (x.weekdays = d))} />
            )}
          </div>
        );
      })}
      <div className="pick">
        {LIBRARY_QUESTIONS.filter((l) => !p.list.some((q) => q.id === l.id)).map((l) => (
          <button type="button" key={l.id} className="chip" onClick={() => add(l)}>
            + <Glyph emoji={l.icon} /> {questionName({ ...l, text: "" }, t, locale)}
          </button>
        ))}
        <button type="button" className="chip" onClick={() => add({ id: newId(), icon: "🙋" })}>
          + {t("ownQuestion")}
        </button>
      </div>
    </>
  );
}
