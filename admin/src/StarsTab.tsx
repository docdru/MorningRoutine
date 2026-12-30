import { api, type Child } from "./api";
import { clockText, dayText, useText } from "./i18n";
import { glyph, iconName, TREATS } from "./icons";
import { Card, Glyph, StepperRow } from "./ui";
import type { Act, Edit } from "./useChild";

export function StarsTab(p: { child: Child; edit: Edit; act: Act }) {
  const { t, locale } = useText();
  const { child, edit } = p;
  const { starGoal: goal, treatIcon: treat } = child.routine;
  // A full row stays until the next star, as on the tablet.
  const row = child.stars > 0 && child.stars % goal === 0 ? goal : child.stars % goal;
  const give = (n: number) => void p.act(() => api.giveStars(child.id, n), (c) => c);
  return (
    <>
      <Card title={t("treatCard")}>
        <p className="stars" role="img" aria-label={t("ofGoal", { n: row, goal })}>
          {"★".repeat(row)}
          {"☆".repeat(goal - row)} <Glyph emoji={treat} />
        </p>
        <p>{t("count", { stars: child.stars, streak: child.streak, best: child.best })}</p>
        <p className="muted">{t("starHint")}</p>
        <div className="row">
          <button type="button" onClick={() => give(1)}>
            +1 ★
          </button>
          <button type="button" disabled={child.stars === 0} onClick={() => give(-1)}>
            −1 ★
          </button>
          <button
            type="button"
            className="link"
            onClick={() => {
              if (confirm(t("resetSure"))) void p.act(() => api.resetStars(child.id), (c) => c);
            }}
          >
            {t("reset")}
          </button>
        </div>
        <StepperRow
          label={t("goal")}
          value={goal}
          min={1}
          max={30}
          unit=" ★"
          onChange={(v) => edit((r) => void (r.starGoal = v))}
        />
        <div className="row line">
          <span className="grow">{t("treat")}</span>
          <span className="pick">
            {TREATS.map((icon) => (
              <button
                type="button"
                key={icon}
                title={iconName(icon, locale)}
                aria-label={iconName(icon, locale)}
                aria-pressed={glyph(icon) === glyph(treat)}
                onClick={() => edit((r) => void (r.treatIcon = icon))}
              >
                <Glyph emoji={icon} />
              </button>
            ))}
          </span>
        </div>
      </Card>
      <Card title={t("last")}>
        {child.mornings.length === 0 && <p className="muted">{t("noMornings")}</p>}
        {child.mornings.map((m) => (
          <div key={m.date} className="row line">
            <span className="grow">
              {dayText(locale, m.date)}
              <br />
              <span className="muted">
                {[
                  m.finished_at === null
                    ? t("finished")
                    : t("outAt", { time: clockText(m.finished_at) }),
                  !m.star && t("tooLate"),
                  t(m.source === "watch" ? "watch" : "tablet"),
                ]
                  .filter(Boolean)
                  .join(", ")}
              </span>
            </span>
            <span className="stars">{m.star ? "★" : ""}</span>
          </div>
        ))}
      </Card>
      {child.extra_stars.length > 0 && (
        <Card title={t("lastExtra")}>
          {child.extra_stars.map((x) => (
            <div key={`${x.date} ${x.start}`} className="row line">
              <span className="grow">
                {x.name || t("extra")}
                <br />
                <span className="muted">
                  {[dayText(locale, x.date), x.finished_at !== null && t("doneAt", { time: clockText(x.finished_at) })]
                    .filter(Boolean)
                    .join(", ")}
                </span>
              </span>
              <span className="stars">★</span>
            </div>
          ))}
        </Card>
      )}
    </>
  );
}
