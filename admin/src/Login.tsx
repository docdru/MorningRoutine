import { type FormEvent, useEffect, useState } from "react";
import { api, type Me } from "./api";
import { errorText, useText } from "./i18n";
import { reasonOf } from "./saver";

export function Login({ onLogin }: { onLogin: (me: Me) => void }) {
  const { t } = useText();
  const [sso, setSso] = useState<string | null | undefined>(undefined);
  const [error, setError] = useState(() => {
    const failed = new URLSearchParams(location.search).get("sso_error");
    return failed ? (failed === "not_allowed" ? "sso_not_allowed" : "sso") : "";
  });
  useEffect(() => {
    api.auth().then(
      (a) => setSso(a.sso_label),
      () => setSso(null),
    );
  }, []);
  const submit = (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault();
    const data = new FormData(e.currentTarget);
    api.login(String(data.get("username")), String(data.get("password"))).then(onLogin, (e: unknown) =>
      setError(reasonOf(e)),
    );
  };
  if (sso === undefined) return null;
  return (
    <main className="login card">
      <h1>Morning Routine</h1>
      {error && (
        <p role="alert" className="danger">
          {errorText(t, error)}
        </p>
      )}
      {sso ? (
        <a className="primary" href="/api/admin/oidc/login">
          {t("signInWith", { name: sso })}
        </a>
      ) : (
        <form onSubmit={submit}>
          <label className="field">
            {t("user")}
            <input name="username" autoComplete="username" required maxLength={100} />
          </label>
          <label className="field">
            {t("password")}
            <input type="password" name="password" autoComplete="current-password" required maxLength={500} />
          </label>
          <button className="primary">{t("signIn")}</button>
        </form>
      )}
    </main>
  );
}
