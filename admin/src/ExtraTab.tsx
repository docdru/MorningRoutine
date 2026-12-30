import type { Child, Extra, Step } from "./api";
import { type Key, useText } from "./i18n";
import { COLORS, colorOf, css, iconName } from "./icons";
import { IconPicker, newId } from "./RoutineTab";
import { Card, Check, Chip, Stepper, TextField, Tile, TimeField, Weekdays } from "./ui";
import type { Edit } from "./useChild";
import { type Ring, Watch } from "./Watch";

const MAX_STEPS = 12;
const MAX_EXTRAS = 10;

const newStep = (icon: string, others: Step[], minutes = 5): Step => ({
  id: `${newId()}-${others.length}`,
  icon,
  enabled: true,
  checkBackAfter: 0,
  weekdays: [],
  label: "",
  minutes,
  reminders: 0,
  color: COLORS.find((c) => !others.some((s) => s.color === c)) ?? COLORS[others.length % COLORS.length],
  questions: [],
});

type Template = Pick<Extra, "kind" | "start" | "end" | "remindEvery"> & { name: Key; icons: string[] };
const TEMPLATES: Template[] = [
  { name: "extraEvening", kind: "routine", start: 1140, end: 1170, remindEvery: 0, icons: ["🧹", "🪥", "🌙"] },
  { name: "extraBag", kind: "checklist", start: 960, end: 1080, remindEvery: 30, icons: ["📚", "🍱", "⚽"] },
];

/** When a routine begins: it ends at its end time, with the steps back to back before it. */
export const startOf = (x: Extra) =>
  x.kind === "checklist" ? x.start : Math.max(0, x.end - x.steps.reduce((sum, s) => sum + s.minutes, 0));

function ringOf(x: Extra): Ring {
  if (x.kind === "checklist") {
    const part = 60 / x.steps.length;
    const steps = x.steps.map((s, i) => ({ color: css(colorOf(s, i)), start: i * part, end: (i + 1) * part }));
    return { wake: 0, leave: 60, steps, checklist: true };
  }
  let at = startOf(x);
  const steps = x.steps.map((s, i) => ({ color: css(colorOf(s, i)), start: at, end: (at += s.minutes) }));
  return { wake: startOf(x), leave: x.end, steps };
}

export function ExtraTab({ child, edit }: { child: Child; edit: Edit }) {
  const { t } = useText();
  const { extras } = child.routine;
  const add = ({ name, icons, ...times }: Template) =>
    edit((r) => {
      const steps: Step[] = [];
      for (const icon of icons) steps.push(newStep(icon, steps));
      r.extras.push({ id: newId(), name: t(name), enabled: true, weekdays: [], onDaysOff: false, ...times, steps });
    });
  return (
    <>
      <Card title={t("extra")}>
        <p className="muted">{t("extraHint")}</p>
        {extras.length < MAX_EXTRAS && (
          <div className="pick">
            {TEMPLATES.map((x) => (
              <button type="button" key={x.name} className="primary" onClick={() => add(x)}>
                + {t(x.name)}
              </button>
            ))}
          </div>
        )}
      </Card>
      {extras.map((x) => (
        <ExtraCard
          key={x.id}
          extra={x}
          put={(change) =>
            edit((r) => {
              const mine = r.extras.find((y) => y.id === x.id);
              if (mine) change(mine);
            })
          }
          remove={() => edit((r) => void (r.extras = r.extras.filter((y) => y.id !== x.id)))}
        />
      ))}
    </>
  );
}

function ExtraCard(p: { extra: Extra; put: (change: (x: Extra) => void) => void; remove: () => void }) {
  const { t, locale } = useText();
  const { extra: x, put } = p;
  const list = x.kind === "checklist";
  const first = x.steps[0];
  return (
    <Card title={x.name || t(list ? "checklist" : "timedRoutine")}>
      <div className="extra">
        <div>
          <TextField label={t("name")} value={x.name} onSave={(v) => put((y) => void (y.name = v))} />
          <Check on={x.enabled} onChange={(v) => put((y) => void (y.enabled = v))}>
            {t("on")}
          </Check>
          <div className="pick">
            {(["routine", "checklist"] as const).map((k) => (
              <Chip
                key={k}
                on={x.kind === k}
                onClick={() =>
                  put((y) => {
                    y.start = Math.min(startOf(y), y.end - 1);
                    y.kind = k;
                  })
                }
              >
                {t(k === "routine" ? "timedRoutine" : "checklist")}
              </Chip>
            ))}
          </div>
          <p className="muted">{t(list ? "checklistHint" : "timedHint")}</p>
          <div className="row">
            {list && (
              <>
                <span>{t("from")}</span>
                <TimeField
                  label={t("from")}
                  value={x.start}
                  onSave={(v) =>
                    put((y) => {
                      y.start = Math.min(v, 1438);
                      if (y.end <= y.start) y.end = Math.min(y.start + 60, 1439);
                    })
                  }
                />
              </>
            )}
            <span>{t(list ? "to" : "endsAt")}</span>
            <TimeField
              label={t(list ? "to" : "endsAt")}
              value={x.end}
              onSave={(v) =>
                put((y) => {
                  y.end = Math.max(v, 1);
                  if (y.start >= y.end) y.start = Math.max(y.end - 60, 0);
                })
              }
            />
          </div>
          {list && (
            <>
              <h3>{t("remindEvery")}</h3>
              <div className="pick">
                {[0, 10, 15, 30, 60].map((n) => (
                  <Chip key={n} on={x.remindEvery === n} onClick={() => put((y) => void (y.remindEvery = n))}>
                    {n ? `${n}'` : t("never")}
                  </Chip>
                ))}
              </div>
            </>
          )}
          <h3>{t("days")}</h3>
          <Weekdays days={x.weekdays} onChange={(d) => put((y) => void (y.weekdays = d))} />
          <Check on={x.onDaysOff} onChange={(v) => put((y) => void (y.onDaysOff = v))}>
            {t("onDaysOff")}
          </Check>
        </div>
        <div className="watch">
          <Watch
            now={startOf(x)}
            ring={ringOf(x)}
            icon={first && { emoji: first.icon, color: css(colorOf(first, 0)) }}
            label={x.name}
          />
        </div>
      </div>
      <h3>{t(list ? "things" : "steps")}</h3>
      <div className="steps">
        {x.steps.map((s, i) => (
          <Row key={s.id} step={s} index={i} count={x.steps.length} timed={!list} put={put} />
        ))}
      </div>
      {x.steps.length < MAX_STEPS && (
        <details open={x.steps.length === 0}>
          <summary>{t("addPicture")}</summary>
          <IconPicker value="" onPick={(icon) => put((y) => void y.steps.push(newStep(icon, y.steps)))} />
        </details>
      )}
      <button type="button" className="link danger" onClick={p.remove}>
        {t("delete")}: {x.name || iconName(first?.icon ?? "🙋", locale)}
      </button>
    </Card>
  );
}

function Row(p: {
  step: Step;
  index: number;
  count: number;
  timed: boolean;
  put: (change: (x: Extra) => void) => void;
}) {
  const { t, locale } = useText();
  const { step, index: i } = p;
  const name = iconName(step.icon, locale);
  const put = (change: (s: Step) => void) => p.put((x) => change(x.steps[i]));
  const move = (by: number) =>
    p.put(({ steps }) => void ([steps[i], steps[i + by]] = [steps[i + by], steps[i]]));
  return (
    <div className="step">
      <span className="move">
        <button type="button" aria-label={`${name}: ${t("up")}`} disabled={i === 0} onClick={() => move(-1)}>
          ▲
        </button>
        <button
          type="button"
          aria-label={`${name}: ${t("down")}`}
          disabled={i === p.count - 1}
          onClick={() => move(1)}
        >
          ▼
        </button>
      </span>
      <Tile emoji={step.icon} color={css(colorOf(step, i))} />
      <span className="name">{name}</span>
      {p.timed && (
        <>
          <Stepper
            label={`${name}: ${t("minutes")}`}
            value={step.minutes}
            min={1}
            max={60}
            unit="'"
            onChange={(v) => put((s) => void (s.minutes = v))}
          />
          <Stepper
            label={`${name}: ${t("reminders")}`}
            value={step.reminders}
            min={0}
            max={6}
            unit="×"
            onChange={(v) => put((s) => void (s.reminders = v))}
          />
        </>
      )}
      <button
        type="button"
        className="link"
        aria-label={`${t("remove")}: ${name}`}
        onClick={() => p.put((x) => void x.steps.splice(i, 1))}
      >
        ✕
      </button>
    </div>
  );
}
