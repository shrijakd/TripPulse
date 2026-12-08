/** "12s ago", "4m ago", "3h ago"; an absolute time beyond a day. */
export function ago(iso: string | null | undefined, now: Date = new Date()): string {
  if (!iso) return '';
  const then = new Date(iso);
  const seconds = Math.round((now.getTime() - then.getTime()) / 1000);
  if (seconds < 5) return 'just now';
  if (seconds < 60) return `${seconds}s ago`;
  if (seconds < 3600) return `${Math.floor(seconds / 60)}m ago`;
  if (seconds < 86_400) return `${Math.floor(seconds / 3600)}h ago`;
  return then.toISOString().slice(0, 16).replace('T', ' ');
}

export function time(iso: string | null | undefined): string {
  if (!iso) return '';
  return new Date(iso).toISOString().slice(11, 19);
}

/** HOLD_TOUR -> Hold tour */
export function label(constant: string | null | undefined): string {
  if (!constant) return '';
  const words = constant.toLowerCase().split('_');
  return words.map((w, i) => (i === 0 ? w.charAt(0).toUpperCase() + w.slice(1) : w)).join(' ');
}

/** A CSS class fragment from an enum value. */
export function cls(value: string | null | undefined): string {
  return (value ?? 'none').toLowerCase().replace(/[^a-z0-9]+/g, '-');
}
