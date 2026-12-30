/** The watch's clock, 240 x 240, as docs/preview/face.js in docdru/focuspinetime draws it. */
import { glyph, WAKE_COLOR } from "./icons";

export interface Ring {
  wake: number;
  leave: number;
  steps: { color: string; start: number; end: number }[];
  /** The steps are equal parts of the ring instead, given as minutes from 0 to 60. */
  checklist?: boolean;
}

const at = (r: number, deg: number): [number, number] => [
  120 + r * Math.sin((deg * Math.PI) / 180),
  120 - r * Math.cos((deg * Math.PI) / 180),
];
const minuteAngle = (m: number) => (m * 6) % 360;

function Line(p: { deg: number; from: number; to: number; width: number; color: string }) {
  const [x1, y1] = at(p.from, p.deg);
  const [x2, y2] = at(p.to, p.deg);
  return <line {...{ x1, y1, x2, y2 }} stroke={p.color} strokeWidth={p.width} strokeLinecap="round" />;
}

function pie(r: number, start: number, end: number): string {
  const sweep = Math.min((end - start) * 6, 359.9);
  const [x, y] = at(r, minuteAngle(start));
  const [u, v] = at(r, minuteAngle(start) + sweep);
  return `M120 120L${x} ${y}A${r} ${r} 0 ${sweep > 180 ? 1 : 0} 1 ${u} ${v}Z`;
}

/** What is left of the routine at `now`: the last hour before leaving, so nothing overlaps. */
function left(ring: Ring, now: number) {
  if (ring.checklist) return ring.steps;
  const begin = Math.max(ring.wake, ring.leave - 60, now);
  const first = ring.steps[0]?.start ?? ring.leave;
  return [{ color: WAKE_COLOR, start: ring.wake, end: first }, ...ring.steps]
    .map((s) => ({ ...s, start: Math.max(s.start, begin) }))
    .filter((s) => s.end > s.start);
}

/** `now` in minutes after midnight. The icon sits beside the hands, where they leave room. */
export function Watch(p: {
  now: number;
  ring?: Ring;
  icon?: { emoji: string; color: string };
  label: string;
}) {
  const slices = p.ring ? left(p.ring, p.now) : [];
  const hour = (p.now / 2) % 360;
  const minute = minuteAngle(p.now);
  const gap = (a: number, b: number) => {
    const d = Math.abs(a - b) % 360;
    return Math.min(d, 360 - d);
  };
  const free = (a: number) => Math.min(gap(a, hour), gap(a, minute));
  const [ix, iy] = at(
    44,
    [180, 0, 270, 90].reduce((a, b) => (free(b) > free(a) ? b : a)),
  );
  return (
    <svg viewBox="0 0 240 240" role="img" aria-label={p.label}>
      <rect width="240" height="240" />
      {slices.map((s) => (
        <path key={s.start} d={pie(119, s.start, s.end)} fill={s.color} />
      ))}
      {slices.length > 0 && <circle cx="120" cy="120" r="101" />}
      {slices.slice(p.ring?.checklist ? 0 : 1).map((s) => (
        <Line key={s.start} deg={minuteAngle(s.start)} from={101} to={119} width={3} color="#000" />
      ))}
      {Array.from({ length: 60 }, (_, i) => {
        const covered = slices.some((s) => (i * 6 - minuteAngle(s.start) + 360) % 360 <= (s.end - s.start) * 6);
        const five = i % 5 === 0;
        const color = covered ? "#000" : five ? "#fff" : "#808080";
        return <Line key={i} deg={i * 6} from={five ? 109 : 114} to={119} width={five ? 4 : 2} color={color} />;
      })}
      {Array.from({ length: 12 }, (_, i) => {
        const [x, y] = at(84, (i + 1) * 30);
        return (
          <text key={i} x={x} y={y} className="hour">
            {i + 1}
          </text>
        );
      })}
      {p.icon && (
        <>
          <circle cx={ix} cy={iy} r="29" />
          <text x={ix} y={iy} className="picture" fill={p.icon.color}>
            {glyph(p.icon.emoji)}
          </text>
        </>
      )}
      <Line deg={hour} from={0} to={48} width={18} color="#000" />
      <Line deg={hour} from={0} to={48} width={12} color="#6db3f2" />
      <Line deg={minute} from={0} to={100} width={13} color="#000" />
      <Line deg={minute} from={0} to={100} width={7} color="#fff" />
      <circle cx="120" cy="120" r="9" fill="#fff" />
    </svg>
  );
}
