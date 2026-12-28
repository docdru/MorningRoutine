import { api, ApiError, type Child, type Routine } from "./api";

const WAIT = 400; // ms after the last tap, so that "+ + +" is saved once
const RETRY = 5000;

export const reasonOf = (e: unknown) => (e instanceof ApiError ? e.reason : "failed");

/**
 * Holds one child with its routine. Edits show at once and are saved in the background, one
 * request at a time and always with the version they are based on.
 */
export class Saver {
  child: Child | null = null;
  private dirty = false;
  private running: Promise<void> | null = null;
  private timer: ReturnType<typeof setTimeout> | undefined;

  constructor(
    readonly id: number,
    private readonly onError: (reason: string) => void,
    private readonly changed: (child: Child | null, saving: boolean) => void,
  ) {}

  get saving(): boolean {
    return this.dirty || this.running !== null;
  }

  private show(child: Child | null) {
    this.child = child;
    this.changed(child, this.saving);
  }

  async load() {
    try {
      const fresh = await api.child(this.id);
      const old = this.child !== null && fresh.version < this.child.version;
      if (!this.saving && !old) this.show(fresh);
    } catch (e) {
      this.onError(reasonOf(e));
    }
  }

  edit = (change: (routine: Routine) => void) => {
    if (!this.child) return;
    const routine = structuredClone(this.child.routine);
    change(routine);
    this.dirty = true;
    this.show({ ...this.child, routine });
    clearTimeout(this.timer);
    this.timer = setTimeout(() => void this.flush(), WAIT);
  };

  /** Save what is waiting; resolves when everything is on the server or has failed. */
  flush(): Promise<void> {
    clearTimeout(this.timer);
    this.running ??= this.save().finally(() => {
      this.running = null;
      this.changed(this.child, this.saving);
    });
    return this.running;
  }

  private async save() {
    while (this.dirty && this.child) {
      const { version, routine } = this.child;
      this.dirty = false;
      try {
        const saved = await api.saveRoutine(this.id, version, routine);
        // Taps made meanwhile stay; the next round saves them on top of the new version.
        this.show(this.dirty ? { ...saved, routine: this.child.routine } : saved);
      } catch (e) {
        const reason = reasonOf(e);
        this.onError(reason);
        if (reason === "offline") {
          this.dirty = true;
          clearTimeout(this.timer);
          this.timer = setTimeout(() => void this.flush(), RETRY);
          return;
        }
        this.dirty = false;
        this.show(await api.child(this.id).catch(() => this.child));
      }
    }
  }

  /** Anything else that changes the child on the server, after the waiting edits. */
  act = async <R>(request: () => Promise<R>, pick: (answer: R) => Child): Promise<R | undefined> => {
    await this.flush();
    if (this.dirty) return undefined; // offline, and already said so
    try {
      const answer = await request();
      const next = pick(answer);
      // An edit made while waiting is kept.
      this.show(this.dirty && this.child ? { ...next, routine: this.child.routine } : next);
      return answer;
    } catch (e) {
      this.onError(reasonOf(e));
      return undefined;
    }
  };
}
