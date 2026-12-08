import type { OpsSnapshot, OverrideAction, Session, User } from './types';

/** An HTTP failure with the server's problem detail (RFC 7807) when there is one. */
export class ApiError extends Error {
  constructor(
    readonly status: number,
    message: string,
  ) {
    super(message);
  }
}

export async function problemMessage(response: Response): Promise<string> {
  try {
    const body = (await response.json()) as { detail?: string; title?: string };
    return body.detail ?? body.title ?? `HTTP ${response.status}`;
  } catch {
    return `HTTP ${response.status}`;
  }
}

async function call<T>(path: string, init: RequestInit, token?: string): Promise<T> {
  const headers = new Headers(init.headers);
  headers.set('Accept', 'application/json');
  if (token) headers.set('Authorization', `Bearer ${token}`);
  if (init.body) headers.set('Content-Type', 'application/json');
  const response = await fetch(path, { ...init, headers, cache: 'no-store' });
  if (!response.ok) {
    throw new ApiError(response.status, await problemMessage(response));
  }
  return (await response.json()) as T;
}

export async function login(username: string, password: string): Promise<Session> {
  try {
    const r = await call<{ accessToken: string; expiresAt: string; user: User }>('/api/v1/auth/login', {
      method: 'POST',
      body: JSON.stringify({ username, password }),
    });
    return { token: r.accessToken, expiresAt: r.expiresAt, user: r.user };
  } catch (e) {
    if (e instanceof ApiError && e.status === 429) {
      throw new ApiError(429, 'Too many failed sign-ins. Wait a few minutes and try again.');
    }
    throw e;
  }
}

export const me = (token: string) =>
  call<{ user: User; expiresAt: string }>('/api/v1/auth/me', { method: 'GET' }, token);

export const snapshot = (token: string) => call<OpsSnapshot>('/api/v1/ops/snapshot', { method: 'GET' }, token);

/** The orchestrator's saga record, passed through as it comes. */
export const sagaDetail = (token: string, sagaId: string) =>
  call<Record<string, unknown>>(`/api/v1/ops/sagas/${encodeURIComponent(sagaId)}`, { method: 'GET' }, token);

export const override = (token: string, sagaId: string, action: OverrideAction, note: string) =>
  call<Record<string, unknown>>(
    `/api/v1/ops/sagas/${encodeURIComponent(sagaId)}/${action}`,
    { method: 'POST', body: JSON.stringify(note.trim() ? { note: note.trim() } : {}) },
    token,
  );

export interface MessageDetail {
  messageId: string;
  customerMessage?: { subject?: string; body?: string; language?: string; channel?: string };
  agentSummary?: { headline?: string; summary?: string; recommendedActions?: string[]; riskFlags?: string[] };
  generationMode?: string;
  fallbackReason?: string | null;
}

export const message = (token: string, messageId: string) =>
  call<MessageDetail>(`/api/v1/ops/messages/${encodeURIComponent(messageId)}`, { method: 'GET' }, token);
