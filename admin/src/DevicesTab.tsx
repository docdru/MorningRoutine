import { useState } from "react";
import { api, type Child } from "./api";
import { errorText, momentText, useText } from "./i18n";
import { reasonOf } from "./saver";
import { Card, TextField } from "./ui";
import type { Act } from "./useChild";

export function DevicesTab(p: {
  child: Child;
  act: Act;
  say: (text: string) => void;
  onChildren: () => void;
}) {
  const { t, locale } = useText();
  const { child } = p;
  const [code, setCode] = useState("");
  const contact = (when: string) => t("lastContact", { when: momentText(locale, when) });
  const guard = (request: Promise<void>) =>
    request.catch((e: unknown) => p.say(errorText(t, reasonOf(e))));
  return (
    <>
      <Card title={t("watch")}>
        {child.watch_seen_at ? (
          <p>
            {t(child.watch_current ? "watchNow" : "watchOld")}
            <br />
            <span className="muted">{contact(child.watch_seen_at)}</span>
          </p>
        ) : (
          <p>{t("watchNever")}</p>
        )}
      </Card>
      <Card title={t("phones")}>
        {child.devices.length === 0 && <p className="muted">{t("noDevices")}</p>}
        {child.devices.map((d) => {
          const name = d.name || t("unnamed");
          return (
            <div key={d.id} className="row line">
              <span className="grow">
                <b>{name}</b>
                <br />
                <span className="muted">
                  {d.app_version} {contact(d.last_seen_at ?? d.paired_at)}
                </span>
              </span>
              <button
                type="button"
                className="link"
                onClick={() => {
                  if (confirm(t("removeSure", { name })))
                    void p.act(() => api.removeDevice(child.id, d.id), (c) => c);
                }}
              >
                {t("remove")}
              </button>
            </div>
          );
        })}
      </Card>
      <Card title={t("connect")}>
        <p>{t("connectHint", { name: child.name })}</p>
        {code && (
          <>
            <p className="code">{code}</p>
            <p className="muted">{t("codeValid")}</p>
          </>
        )}
        <button
          type="button"
          className="primary"
          onClick={() => void guard(api.pairing(child.id).then((c) => setCode(c.code)))}
        >
          {t("showCode")}
        </button>
      </Card>
      <Card title={t("child")}>
        <TextField
          label={t("childName")}
          maxLength={40}
          value={child.name}
          onSave={(name) => {
            if (name) void p.act(() => api.rename(child.id, name), (c) => c).then(p.onChildren);
          }}
        />
        <button
          type="button"
          className="link danger"
          onClick={() => {
            if (confirm(t("deleteChildSure", { name: child.name })))
              void guard(api.deleteChild(child.id).then(p.onChildren));
          }}
        >
          {t("deleteChild", { name: child.name })}
        </button>
      </Card>
    </>
  );
}
