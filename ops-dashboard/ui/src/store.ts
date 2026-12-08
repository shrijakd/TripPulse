import type { BookingView, DisruptionView, OpsDelta, OpsSnapshot, SagaView } from './types';

/**
 * The live picture in the browser. Pure: (state, event) -> state, so the protocol rules are
 * unit-tested without a socket.
 *
 * Protocol (see LiveUpdates.java): subscribe first and buffer deltas, then load a snapshot, then
 * apply every delta whose toVersion is newer than the snapshot. Deltas carry the full state of each
 * entity, so a part applied twice is harmless. A delta that starts after the last version seen
 * means something was missed: the state asks for a fresh snapshot.
 */
export interface LiveState {
  phase: 'connecting' | 'loading' | 'live' | 'resync';
  baseline: number; // version of the snapshot in use
  version: number; // newest version applied
  disruptions: Map<string, DisruptionView>;
  bookings: Map<string, BookingView>;
  sagas: Map<string, SagaView>;
  buffered: OpsDelta[];
  updatedAt: string | null;
}

export type LiveEvent =
  | { type: 'connecting' }
  | { type: 'subscribed' }
  | { type: 'snapshot'; snapshot: OpsSnapshot }
  | { type: 'delta'; delta: OpsDelta };

/** Deltas held while the snapshot loads; beyond this the snapshot is simply fetched again. */
const MAX_BUFFERED = 500;

export const initialState: LiveState = {
  phase: 'connecting',
  baseline: 0,
  version: 0,
  disruptions: new Map(),
  bookings: new Map(),
  sagas: new Map(),
  buffered: [],
  updatedAt: null,
};

export function reduce(state: LiveState, event: LiveEvent): LiveState {
  switch (event.type) {
    case 'connecting':
      return { ...state, phase: 'connecting', buffered: [] };
    case 'subscribed':
      return { ...state, phase: 'loading', buffered: [] };
    case 'snapshot': {
      const s = event.snapshot;
      let next: LiveState = {
        ...state,
        phase: 'live',
        baseline: s.version,
        version: s.version,
        disruptions: byKey(s.disruptions, (d) => d.key),
        bookings: byKey(s.bookings, (b) => b.bookingId),
        sagas: byKey(s.sagas, (x) => x.sagaId),
        buffered: [],
        updatedAt: s.at,
      };
      for (const delta of state.buffered) {
        next = applyDelta(next, delta);
      }
      return next;
    }
    case 'delta':
      if (state.phase === 'loading') {
        return state.buffered.length >= MAX_BUFFERED
          ? { ...state, phase: 'resync', buffered: [] }
          : { ...state, buffered: [...state.buffered, event.delta] };
      }
      if (state.phase !== 'live') {
        return state;
      }
      return applyDelta(state, event.delta);
  }
}

function applyDelta(state: LiveState, delta: OpsDelta): LiveState {
  if (delta.toVersion <= state.baseline) {
    return state; // already in the snapshot
  }
  if (delta.fromVersion > state.version) {
    return { ...state, phase: 'resync' }; // a gap: something was missed
  }
  const disruptions = new Map(state.disruptions);
  const bookings = new Map(state.bookings);
  const sagas = new Map(state.sagas);
  delta.disruptions.forEach((d) => disruptions.set(d.key, d));
  delta.bookings.forEach((b) => bookings.set(b.bookingId, b));
  delta.sagas.forEach((s) => sagas.set(s.sagaId, s));
  delta.removed.disruptions.forEach((k) => disruptions.delete(k));
  delta.removed.bookings.forEach((k) => bookings.delete(k));
  delta.removed.sagas.forEach((k) => sagas.delete(k));
  return {
    ...state,
    version: Math.max(state.version, delta.toVersion),
    disruptions,
    bookings,
    sagas,
    updatedAt: delta.at,
  };
}

function byKey<T>(items: T[], key: (item: T) => string): Map<string, T> {
  return new Map(items.map((item) => [key(item), item]));
}

// ---------------------------------------------------------------------------------------------
// Derived views
// ---------------------------------------------------------------------------------------------

export interface Kpis {
  activeDisruptions: number;
  affectedBookings: number;
  inFlight: number;
  awaitingApproval: number;
  needsAttention: number;
  rebooked: number;
}

const IN_FLIGHT = new Set(['STARTED', 'RUNNING', 'COMPENSATING']);

export function kpis(state: LiveState, now: Date): Kpis {
  let inFlight = 0;
  let awaitingApproval = 0;
  let needsAttention = 0;
  let rebooked = 0;
  for (const b of state.bookings.values()) {
    if (b.sagaStatus && IN_FLIGHT.has(b.sagaStatus)) inFlight++;
    if (b.sagaStatus === 'AWAITING_APPROVAL') awaitingApproval++;
    if (b.sagaStatus === 'FAILED') needsAttention++;
    if (b.outcome === 'REBOOKED') rebooked++;
  }
  let activeDisruptions = 0;
  for (const d of state.disruptions.values()) {
    if (!d.windowEnd || new Date(d.windowEnd) > now) activeDisruptions++;
  }
  return {
    activeDisruptions,
    affectedBookings: state.bookings.size,
    inFlight,
    awaitingApproval,
    needsAttention,
    rebooked,
  };
}

export type BookingFilter = 'all' | 'attention' | 'approval' | 'inflight' | 'done';

export function matchesFilter(b: BookingView, filter: BookingFilter): boolean {
  switch (filter) {
    case 'all':
      return true;
    case 'attention':
      return b.sagaStatus === 'FAILED';
    case 'approval':
      return b.sagaStatus === 'AWAITING_APPROVAL';
    case 'inflight':
      return b.sagaStatus != null && IN_FLIGHT.has(b.sagaStatus);
    case 'done':
      return b.outcome != null;
  }
}

/** Most urgent first (failed, waiting for approval, in flight), then most recent. */
export function visibleBookings(
  state: LiveState,
  filter: BookingFilter,
  disruptionKey: string | null,
  query: string,
  limit: number,
): { rows: BookingView[]; total: number } {
  const q = query.trim().toLowerCase();
  const all = [...state.bookings.values()].filter(
    (b) =>
      matchesFilter(b, filter) &&
      (disruptionKey == null || b.impactKey === disruptionKey) &&
      (q === '' ||
        b.bookingId.toLowerCase().includes(q) ||
        (b.customer ?? '').toLowerCase().includes(q)),
  );
  all.sort((a, b) => urgency(a) - urgency(b) || (b.updatedAt ?? '').localeCompare(a.updatedAt ?? ''));
  return { rows: all.slice(0, limit), total: all.length };
}

function urgency(b: BookingView): number {
  switch (b.sagaStatus) {
    case 'FAILED':
      return 0;
    case 'AWAITING_APPROVAL':
      return 1;
    case 'STARTED':
    case 'RUNNING':
    case 'COMPENSATING':
      return 2;
    default:
      return 3;
  }
}

/** The sagas of one booking, newest first. */
export function sagasOf(state: LiveState, bookingId: string): SagaView[] {
  return [...state.sagas.values()]
    .filter((s) => s.bookingId === bookingId)
    .sort((a, b) => (b.startedAt ?? '').localeCompare(a.startedAt ?? ''));
}
