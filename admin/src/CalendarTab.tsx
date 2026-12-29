import { useState } from "react";
import { api, type Child, type OneOff } from "./api";
import { clockText, dayText, parseDay, useText } from "./i18n";
import { Card, Check, TextField, TimeField } from "./ui";
import type { Act, Edit } from "./useChild";
import { offText } from "./WeekTab";

/** Another leave time for one day. A day that was turned on once has to stay on. */
export function leaveOnce(oneOffs: OneOff[], date: string, leave: number): Omit<OneOff, "date"> {
  const on = oneOffs.find((o) => o.date === date && o.kind === "on");
  return on ? { kind: "on", wake: on.wake, leave } : { kind: "leave", wake: null, leave };
}

export function CalendarTab(p: {
  child: Child;
  edit: Edit;
  act: Act;
  say: (text: string) => void;
}) {
  const { t, locale } = useText();
  const { child, edit } = p;
  const { routine } = child;
  const [date, setDate] = useState("");
  const [from, setFrom] = useState("");
  const [to, setTo] = useState("");
  const [loading, setLoading] = useState(false);
  const today = child.days[0].date;
  const tomorrow = child.days[1];
  const change = routine.oneOffs.some((o) => o.date === tomorrow.date);

  const set = (date: string, one?: Omit<OneOff, "date">) =>
    edit((r) => {
      // Days that are over are of no use any more.
      r.oneOffs = r.oneOffs.filter((o) => o.date !== date && o.date >= today);
      if (one) r.oneOffs.push({ date, ...one });
    });
  const turnOn = (day: string) => {
    const usual = routine.week[parseDay(day).getDay() || 7];
    set(day, { kind: "on", wake: usual?.wake ?? 420, leave: usual?.leave ?? 470 });
  };
  const skip = (day: string) => set(day, { kind: "skip", wake: null, leave: null });

  const getHolidays = async (request: () => ReturnType<typeof api.downloadHolidays>) => {
    setLoading(true);
    const answer = await p.act(request, (a) => a.child);
    setLoading(false);
    if (answer) p.say(t("found", { n: answer.found }));
  };

  return (
    <>
      <Card title={t("tomorrow", { date: dayText(locale, tomorrow.date) })}>
        <p>
          {offText(tomorrow, t) ||
            t("wakeLeave", {
              wake: clockText(tomorrow.wake ?? 0),
              leave: clockText(tomorrow.leave ?? 0),
            })}
        </p>
        <div className="row">
          {!tomorrow.off && (
            <>
              <button type="button" onClick={() => skip(tomorrow.date)}>
                {t("skipTomorrow")}
              </button>
              <label className="row">
                {t("leaveOnce")}
                <TimeField
                  label={t("leaveOnce")}
                  value={tomorrow.leave ?? 0}
                  onSave={(leave) => set(tomorrow.date, leaveOnce(routine.oneOffs, tomorrow.date, leave))}
                />
              </label>
            </>
          )}
          {tomorrow.off && tomorrow.off !== "skipped" && (
            <button type="button" onClick={() => turnOn(tomorrow.date)}>
              {t("onOnce")}
            </button>
          )}
          {change && (
            <button type="button" className="link" onClick={() => set(tomorrow.date)}>
              {t("undo")}
            </button>
          )}
        </div>
      </Card>
      <Card title={t("special")}>
        <p className="muted">{t("specialHint")}</p>
        {routine.oneOffs
          .map((o, i) => ({ ...o, i }))
          .filter((o) => o.date >= today)
          .sort((a, b) => a.date.localeCompare(b.date))
          .map((o) => (
            <div key={o.i} className="row line">
              <span className="grow">
                {dayText(locale, o.date)}:{" "}
                {o.kind === "skip"
                  ? t("skipped")
                  : o.kind === "on"
                    ? t("onAt", { wake: clockText(o.wake ?? 420), leave: clockText(o.leave ?? 470) })
                    : t("leaveAt", { leave: clockText(o.leave ?? 470) })}
              </span>
              {o.kind === "on" &&
                (["wake", "leave"] as const).map((f) => (
                  <TimeField
                    key={f}
                    label={t(f)}
                    value={o[f] ?? 420}
                    onSave={(v) => edit((r) => void (r.oneOffs[o.i][f] = v))}
                  />
                ))}
              <button
                type="button"
                className="link"
                onClick={() => edit((r) => void r.oneOffs.splice(o.i, 1))}
              >
                {t("remove")}
              </button>
            </div>
          ))}
        <div className="row">
          <input
            type="date"
            aria-label={t("date")}
            min={today}
            value={date}
            onChange={(e) => setDate(e.target.value)}
          />
          <button type="button" disabled={!date} onClick={() => skip(date)}>
            {t("skip")}
          </button>
          <button type="button" disabled={!date} onClick={() => turnOn(date)}>
            {t("turnOn")}
          </button>
        </div>
      </Card>
      <Card title={t("holidays")}>
        <Check
          on={routine.publicHolidaysEnabled}
          onChange={(v) => edit((r) => void (r.publicHolidaysEnabled = v))}
        >
          {t("publicOff")}
        </Check>
        <Check on={routine.holidaysEnabled} onChange={(v) => edit((r) => void (r.holidaysEnabled = v))}>
          {t("schoolOff")}
        </Check>
        <TextField
          label={t("municipality")}
          hint={t("municipalityHint")}
          value={routine.municipality}
          onSave={(v) => edit((r) => void (r.municipality = v))}
        />
        <div className="row">
          <button
            type="button"
            className="primary"
            disabled={loading || !routine.municipality}
            onClick={() => void getHolidays(() => api.downloadHolidays(child.id))}
          >
            {t("download")}
          </button>
          <label className={routine.municipality ? "file" : "file disabled"}>
            {t("upload")}
            <input
              type="file"
              accept=".xlsx"
              disabled={loading || !routine.municipality}
              onChange={(e) => {
                const file = e.target.files?.[0];
                e.target.value = "";
                if (file) void getHolidays(() => api.uploadHolidays(child.id, file));
              }}
            />
          </label>
        </div>
        {routine.schoolHolidays.map((h, i) => (
          <div key={`${h.from}${h.to}`} className="row line">
            <span className="grow">
              <Check
                on={h.enabled}
                onChange={(v) => edit((r) => void (r.schoolHolidays[i].enabled = v))}
              >
                {dayText(locale, h.from)} – {dayText(locale, h.to)} {h.name}
              </Check>
            </span>
            <button
              type="button"
              className="link"
              onClick={() => edit((r) => void r.schoolHolidays.splice(i, 1))}
            >
              {t("remove")}
            </button>
          </div>
        ))}
        <div className="row">
          <input type="date" aria-label={t("from")} value={from} onChange={(e) => setFrom(e.target.value)} />
          <input type="date" aria-label={t("to")} value={to} min={from} onChange={(e) => setTo(e.target.value)} />
          <button
            type="button"
            disabled={!from || (to !== "" && to < from)}
            onClick={() => {
              edit((r) => {
                const range = { from, to: to || from, name: "", enabled: true };
                const known = r.schoolHolidays.some((h) => h.from === range.from && h.to === range.to);
                if (!known) r.schoolHolidays.push(range);
                r.schoolHolidays.sort((a, b) => a.from.localeCompare(b.from));
              });
              setFrom("");
              setTo("");
            }}
          >
            {t("add")}
          </button>
        </div>
      </Card>
    </>
  );
}
