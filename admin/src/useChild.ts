import { useEffect, useState } from "react";
import type { Child } from "./api";
import { Saver } from "./saver";

export type Edit = Saver["edit"];
export type Act = Saver["act"];

export function useChild(id: number, onError: (reason: string) => void) {
  const [state, setState] = useState<{ child: Child; saving: boolean; saver: Saver } | null>(null);
  useEffect(() => {
    let shown = true;
    const s = new Saver(id, onError, (child, saving) => {
      if (shown && child) setState({ child, saving, saver: s });
    });
    void s.load();
    // Stars and devices change without this page.
    const refresh = () => document.visibilityState === "visible" && void s.load();
    const every = setInterval(refresh, 30_000);
    document.addEventListener("visibilitychange", refresh);
    const warn = (e: BeforeUnloadEvent) => s.saving && e.preventDefault();
    window.addEventListener("beforeunload", warn);
    return () => {
      shown = false;
      clearInterval(every);
      document.removeEventListener("visibilitychange", refresh);
      window.removeEventListener("beforeunload", warn);
      void s.flush();
    };
  }, [id, onError]);
  return state;
}
