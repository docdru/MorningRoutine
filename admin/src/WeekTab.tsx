import type { Child, Day, VoiceLanguage } from "./api";
import { clockText, dayText, type T, useText, weekdayText } from "./i18n";
import { Bar, Card, Check, Chip, Glyph, StepperRow, TimeField } from "./ui";
import type { Edit } from "./useChild";

const VOICES: Record<VoiceLanguage, string> = {
  en: "English",
  de: "Deutsch",
  gsw: "Züritüütsch",
  el: "Ελληνικά",
};

export function offText(day: Day, t: T): string {
  if (!day.off) return "";
  return t(`off_${day.off}`) + (day.off_name ? ` (${day.off_name})` : "");
}

export function WeekTab({ child, edit }: { child: Child; edit: Edit }) {
  const { t, locale } = useText();
  const { routine } = child;
  const flipVoice = (v: VoiceLanguage) =>
    edit((r) => {
      const next = r.voiceLanguages.includes(v)
        ? r.voiceLanguages.filter((x) => x !== v)
        : [...r.voiceLanguages, v];
      if (next.length > 0) r.voiceLanguages = next; // one stays
    });
  return (
    <>
      <Card title={t("times")}>
        <table className="week">
          <thead>
            <tr>
              <th />
              <th>{t("wake")}</th>
              <th>{t("leave")}</th>
              <th>{t("extras")}</th>
            </tr>
          </thead>
          <tbody>
            {[1, 2, 3, 4, 5, 6, 7].map((d) => {
              const day = routine.week[d] ?? { enabled: false, wake: 420, leave: 470 };
              const name = weekdayText(locale, d, "long");
              return (
                <tr key={d}>
                  <td>
                    <Check
                      on={day.enabled}
                      onChange={(v) => edit((r) => void (r.week[d] = { ...day, enabled: v }))}
                    >
                      {name}
                    </Check>
                  </td>
                  {(["wake", "leave"] as const).map((f) => (
                    <td key={f}>
                      <TimeField
                        label={`${name}: ${t(f)}`}
                        value={day[f]}
                        disabled={!day.enabled}
                        onSave={(v) =>
                          edit((r) => {
                            const next = { ...day, [f]: v };
                            // Leaving is always after waking up.
                            if (next.leave <= next.wake) {
                              if (f === "wake") next.leave = Math.min(v + 50, 1439);
                              else next.wake = Math.max(v - 50, 0);
                            }
                            r.week[d] = next;
                          })
                        }
                      />
                    </td>
                  ))}
                  <td>
                    {routine.steps
                      .filter((s) => s.enabled && s.weekdays.includes(d))
                      .map((s) => (
                        <Glyph key={s.id} emoji={s.icon} />
                      ))}
                  </td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </Card>
      <Card title={t("next7")}>
        {child.days.slice(1, 8).map((d) => (
          <div key={d.date} className={d.off ? "line faded" : "line"}>
            <div className="row">
              <b className="grow">{dayText(locale, d.date)}</b>
              <span>
                {offText(d, t) ||
                  (d.wake !== null && d.leave !== null && `${clockText(d.wake)} – ${clockText(d.leave)}`)}
              </span>
            </div>
            <Bar day={d} routine={routine} />
          </div>
        ))}
      </Card>
      <Card title={t("late")}>
        <StepperRow
          label={t("lateStays")}
          value={routine.lateMaxMinutes}
          min={5}
          max={60}
          unit="'"
          onChange={(v) => edit((r) => void (r.lateMaxMinutes = v))}
        />
        <StepperRow
          label={t("askAgain")}
          value={routine.checkBackRepeatMinutes}
          min={1}
          max={10}
          unit="'"
          onChange={(v) => edit((r) => void (r.checkBackRepeatMinutes = v))}
        />
        <StepperRow
          label={t("askMax")}
          value={Math.max(1, routine.checkBackMaxRepeats)}
          min={1}
          max={5}
          unit="×"
          onChange={(v) => edit((r) => void (r.checkBackMaxRepeats = v))}
        />
      </Card>
      <Card title={t("tablet")}>
        <h3>{t("clock")}</h3>
        <div className="pick">
          {(["slices", "timer"] as const).map((c) => (
            <Chip key={c} on={routine.clockStyle === c} onClick={() => edit((r) => void (r.clockStyle = c))}>
              {t(c)}
            </Chip>
          ))}
        </div>
        <h3>{t("voice")}</h3>
        <div className="pick">
          {(Object.keys(VOICES) as VoiceLanguage[]).map((v) => (
            <Chip key={v} on={routine.voiceLanguages.includes(v)} onClick={() => flipVoice(v)}>
              {VOICES[v]}
            </Chip>
          ))}
        </div>
        <p className="muted">{t("voiceHint")}</p>
        <Check on={routine.mixLanguages} onChange={(v) => edit((r) => void (r.mixLanguages = v))}>
          {t("mix")}
        </Check>
      </Card>
    </>
  );
}
