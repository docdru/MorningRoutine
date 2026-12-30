import { type FormEvent, useCallback, useEffect, useRef, useState } from "react";
import { api, type Child, type ChildRef, type Me } from "./api";
import { CalendarTab } from "./CalendarTab";
import { DevicesTab } from "./DevicesTab";
import { ExtraTab } from "./ExtraTab";
import {
  browserLocale,
  clockText,
  errorText,
  type Locale,
  LocaleContext,
  LOCALES,
  useText,
} from "./i18n";
import { colorOf, css } from "./icons";
import { Login } from "./Login";
import { RoutineTab, sampleDay } from "./RoutineTab";
import { reasonOf } from "./saver";
import { StarsTab } from "./StarsTab";
import { useChild } from "./useChild";
import { Watch } from "./Watch";
import { WeekTab } from "./WeekTab";

const TABS = ["routine", "extra", "week", "calendar", "stars", "devices"] as const;
type Tab = (typeof TABS)[number];

export function App() {
  const [me, setMe] = useState<Me | null | undefined>(undefined);
  const [locale, setLocale] = useState<Locale>(browserLocale);
  const enter = useCallback((next: Me) => {
    if (next.locale) setLocale(next.locale);
    setMe(next);
  }, []);
  useEffect(() => {
    api.me().then(enter, () => setMe(null));
  }, [enter]);
  useEffect(() => {
    document.documentElement.lang = locale;
  }, [locale]);
  if (me === undefined) return null;
  return (
    <LocaleContext.Provider value={locale}>
      {me ? (
        <Admin
          onSignOut={() => setMe(null)}
          onLocale={(next) => {
            setLocale(next);
            void api.setLocale(next).catch(() => undefined);
          }}
        />
      ) : (
        <Login onLogin={enter} />
      )}
    </LocaleContext.Provider>
  );
}

function Admin(p: { onSignOut: () => void; onLocale: (locale: Locale) => void }) {
  const { t, locale } = useText();
  const [children, setChildren] = useState<ChildRef[] | null>(null);
  const [current, setCurrent] = useState<number | null>(null);
  const [adding, setAdding] = useState(false);
  const [tab, setTab] = useState<Tab>("routine");
  const [toast, setToast] = useState<{ text?: string; reason?: string }>({});
  const timer = useRef<ReturnType<typeof setTimeout>>(undefined);
  const { onSignOut } = p;

  const show = useCallback((next: typeof toast) => {
    setToast(next);
    clearTimeout(timer.current);
    timer.current = setTimeout(() => setToast({}), 5000);
  }, []);
  const say = useCallback((text: string) => show({ text }), [show]);
  const onError = useCallback(
    (reason: string) => {
      if (reason === "not_authenticated" || reason === "csrf_failed") onSignOut();
      else show({ reason });
    },
    [onSignOut, show],
  );
  const load = useCallback(
    () =>
      api.children().then(
        (list) => {
          setChildren(list);
          setCurrent((c) => (list.some((x) => x.id === c) ? c : (list[0]?.id ?? null)));
        },
        (e: unknown) => onError(reasonOf(e)),
      ),
    [onError],
  );
  useEffect(() => void load(), [load]);

  const add = (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault();
    const name = String(new FormData(e.currentTarget).get("name")).trim();
    if (!name) return;
    api.addChild(name).then(
      async (child) => {
        await load();
        setCurrent(child.id);
        setAdding(false);
      },
      (e: unknown) => onError(reasonOf(e)),
    );
  };

  const message = toast.reason ? errorText(t, toast.reason) : (toast.text ?? "");
  if (!children) return <Toast text={message} />;
  return (
    <>
      <header>
        <b>Morning Routine</b>
        <div className="kids" role="group" aria-label={t("children")}>
          {children.map((c) => (
            <button type="button" key={c.id} aria-pressed={c.id === current} onClick={() => setCurrent(c.id)}>
              {c.name}
            </button>
          ))}
          <button type="button" aria-label={t("addChild")} onClick={() => setAdding(!adding)}>
            +
          </button>
        </div>
        <nav>
          {TABS.map((x) => (
            <button
              type="button"
              key={x}
              aria-current={x === tab ? "page" : undefined}
              onClick={() => {
                setTab(x);
                scrollTo(0, 0);
              }}
            >
              {t(x)}
            </button>
          ))}
        </nav>
        <span className="row account">
          <select
            aria-label={t("language")}
            value={locale}
            onChange={(e) => p.onLocale(e.target.value as Locale)}
          >
            {Object.entries(LOCALES).map(([code, name]) => (
              <option key={code} value={code}>
                {name}
              </option>
            ))}
          </select>
          <button
            type="button"
            className="link"
            onClick={() => void api.logout().catch(() => undefined).then(onSignOut)}
          >
            {t("signOut")}
          </button>
        </span>
      </header>
      {(adding || children.length === 0) && (
        <form className="card add" onSubmit={add}>
          {children.length === 0 && <p>{t("firstChild")}</p>}
          <div className="row">
            <input name="name" aria-label={t("childName")} placeholder={t("childName")} maxLength={40} autoFocus />
            <button className="primary">{t("addChild")}</button>
          </div>
        </form>
      )}
      {current !== null && (
        <ChildPage key={current} {...{ id: current, tab, say, onError }} onChildren={() => void load()} />
      )}
      <Toast text={message} />
    </>
  );
}

function Toast({ text }: { text: string }) {
  return (
    <div id="toast" role="status">
      {text}
    </div>
  );
}

function ChildPage(p: {
  id: number;
  tab: Tab;
  say: (text: string) => void;
  onError: (reason: string) => void;
  onChildren: () => void;
}) {
  const state = useChild(p.id, p.onError);
  const [selected, select] = useState("");
  if (!state) return null;
  const { child, saving, saver } = state;
  const { edit, act } = saver;
  const step = selected || child.routine.steps[0]?.id || "";
  return (
    <div id="page">
      <main>
        {p.tab === "routine" && <RoutineTab {...{ child, edit, selected: step, select }} />}
        {p.tab === "extra" && <ExtraTab {...{ child, edit }} />}
        {p.tab === "week" && <WeekTab {...{ child, edit }} />}
        {p.tab === "calendar" && <CalendarTab {...{ child, edit, act, say: p.say }} />}
        {p.tab === "stars" && <StarsTab {...{ child, edit, act }} />}
        {p.tab === "devices" && <DevicesTab {...{ child, act, say: p.say, onChildren: p.onChildren }} />}
      </main>
      <Preview child={child} selected={p.tab === "routine" ? step : ""} saving={saving} />
    </div>
  );
}

/** The child's watch in the selected step of the sample day. */
function Preview({ child, selected, saving }: { child: Child; selected: string; saving: boolean }) {
  const { t } = useText();
  const { steps } = child.routine;
  const day = sampleDay(child, selected);
  const shown = day?.steps.filter((s) => s.end > s.start) ?? [];
  const slice = shown.find((s) => s.id === selected) ?? shown[0];
  const index = steps.findIndex((s) => s.id === slice?.id);
  const step = steps[index];
  const label = slice ? t("watchLabel", { name: child.name, time: clockText(slice.start) }) : t("noRoutine");
  return (
    <aside className="card">
      <div className="watch">
        {day && slice && day.wake !== null && day.leave !== null ? (
          <Watch
            now={slice.start + 0.3}
            ring={{
              wake: day.wake,
              leave: day.leave,
              steps: day.steps.map((s) => ({ ...s, color: css(s.color) })),
            }}
            icon={step && { emoji: step.icon, color: css(colorOf(step, index)) }}
            label={label}
          />
        ) : (
          <Watch now={600} label={label} />
        )}
      </div>
      <div>
        <b>{label}</b>
        <p className="muted">{t("autosave")}</p>
        <p className="muted">{t(saving ? "saving" : "saved")}</p>
      </div>
    </aside>
  );
}
