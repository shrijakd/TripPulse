import type { Session } from './types';

/**
 * The access token lives in sessionStorage: it survives a reload, not a closed tab, and is never
 * sent automatically (no cookie, so no CSRF). The strict CSP is what keeps scripts away from it.
 */
const KEY = 'trippulse.session';

export function loadSession(now = new Date()): Session | null {
  try {
    const raw = sessionStorage.getItem(KEY);
    if (!raw) return null;
    const session = JSON.parse(raw) as Session;
    return isExpired(session, now) ? null : session;
  } catch {
    return null;
  }
}

export function saveSession(session: Session): void {
  sessionStorage.setItem(KEY, JSON.stringify(session));
}

export function clearSession(): void {
  sessionStorage.removeItem(KEY);
}

export function isExpired(session: Pick<Session, 'expiresAt'>, now = new Date()): boolean {
  return new Date(session.expiresAt).getTime() <= now.getTime();
}
