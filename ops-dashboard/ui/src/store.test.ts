import { describe, expect, it } from 'vitest';
import { initialState, kpis, reduce, sagasOf, visibleBookings, type LiveState } from './store';
import type { BookingView, OpsDelta, OpsSnapshot, SagaView } from './types';

function booking(id: string, patch: Partial<BookingView> = {}): BookingView {
  return {
    bookingId: id, customer: `Customer ${id}`, language: 'en', impactKey: 'LOC:FCO', disruptionType: 'AIRPORT_CLOSURE',
    severityBand: 'HIGH', severityScore: 70, affectedItems: 2, impactedAt: '2026-12-07T10:00:00Z', latestSagaId: null,
    sagaStatus: 'RUNNING', step: 'HOLD_HOTEL', outcome: null, sagaCount: 1, latestMessage: null,
    updatedAt: '2026-12-07T10:00:00Z', ...patch,
  };
}

function saga(id: string, bookingId: string, startedAt: string): SagaView {
  return {
    sagaId: id, bookingId, impactId: `imp-${bookingId}`, status: 'RUNNING', step: 'HOLD_HOTEL', stepStatus: 'STARTED',
    attempt: 1, detail: null, sequence: 1, startedAt, updatedAt: startedAt, outcome: null, failedStep: null,
    failureReason: null, retryPolicy: 'NOT_RETRYABLE', supersededBy: null, timeline: [], messageId: null,
  };
}

function snapshot(version: number, bookings: BookingView[] = []): OpsSnapshot {
  return { version, at: '2026-12-07T10:00:00Z', disruptions: [], bookings, sagas: [] };
}

function delta(from: number, to: number, bookings: BookingView[] = [], removed: string[] = []): OpsDelta {
  return {
    fromVersion: from, toVersion: to, at: '2026-12-07T10:00:01Z', disruptions: [], bookings, sagas: [],
    removed: { disruptions: [], bookings: removed, sagas: [] },
  };
}

function run(...events: Parameters<typeof reduce>[1][]): LiveState {
  return events.reduce(reduce, initialState);
}

describe('live protocol', () => {
  it('buffers deltas while the snapshot loads and replays only the newer ones', () => {
    const state = run(
      { type: 'subscribed' },
      { type: 'delta', delta: delta(4, 5, [booking('OLD', { step: 'old' })]) },
      { type: 'delta', delta: delta(5, 7, [booking('B1', { step: 'CONFIRM_ALL' })]) },
      { type: 'snapshot', snapshot: snapshot(5, [booking('B1'), booking('OLD')]) },
    );
    expect(state.phase).toBe('live');
    expect(state.version).toBe(7);
    expect(state.bookings.get('B1')?.step).toBe('CONFIRM_ALL');
    expect(state.bookings.get('OLD')?.step).toBe('HOLD_HOTEL'); // the delta at v5 was already in the snapshot
  });

  it('applies every part of a split delta', () => {
    const state = run(
      { type: 'subscribed' },
      { type: 'snapshot', snapshot: snapshot(10) },
      { type: 'delta', delta: delta(10, 12, [booking('A')]) },
      { type: 'delta', delta: delta(10, 12, [booking('B')]) },
    );
    expect([...state.bookings.keys()].sort()).toEqual(['A', 'B']);
    expect(state.phase).toBe('live');
  });

  it('asks for a fresh snapshot when versions jump', () => {
    const state = run(
      { type: 'subscribed' },
      { type: 'snapshot', snapshot: snapshot(10) },
      { type: 'delta', delta: delta(11, 12, [booking('A')]) },
    );
    expect(state.phase).toBe('resync');
    expect(state.bookings.has('A')).toBe(false);
  });

  it('applies removals', () => {
    const state = run(
      { type: 'subscribed' },
      { type: 'snapshot', snapshot: snapshot(1, [booking('A'), booking('B')]) },
      { type: 'delta', delta: delta(1, 2, [], ['A']) },
    );
    expect([...state.bookings.keys()]).toEqual(['B']);
  });

  it('ignores deltas before it has subscribed and on reconnect starts over', () => {
    let state = run({ type: 'delta', delta: delta(0, 1, [booking('A')]) });
    expect(state.bookings.size).toBe(0);
    state = run({ type: 'subscribed' }, { type: 'snapshot', snapshot: snapshot(3) }, { type: 'connecting' });
    expect(state.phase).toBe('connecting');
  });
});

describe('derived views', () => {
  const state = run(
    { type: 'subscribed' },
    {
      type: 'snapshot',
      snapshot: {
        ...snapshot(1, [
          booking('DONE', { sagaStatus: 'COMPLETED', outcome: 'REBOOKED', updatedAt: '2026-12-07T10:05:00Z' }),
          booking('FAILED', { sagaStatus: 'FAILED', customer: 'Grace Hopper' }),
          booking('WAIT', { sagaStatus: 'AWAITING_APPROVAL', impactKey: 'LOC:BCN' }),
          booking('RUN', { sagaStatus: 'RUNNING' }),
        ]),
        sagas: [saga('s1', 'RUN', '2026-12-07T10:00:00Z'), saga('s2', 'RUN', '2026-12-07T10:03:00Z')],
        disruptions: [
          {
            key: 'LOC:FCO', scopeType: 'LOCATION', type: 'AIRPORT_CLOSURE', alertLevel: 'HIGH', windowStart: null,
            windowEnd: '2026-12-07T12:00:00Z', description: null, places: [], source: null, alertCount: 1,
            firstAlertAt: null, lastAlertAt: null, affectedBookings: 3,
          },
        ],
      },
    },
  );

  it('counts the headline figures', () => {
    expect(kpis(state, new Date('2026-12-07T11:00:00Z'))).toEqual({
      activeDisruptions: 1, affectedBookings: 4, inFlight: 1, awaitingApproval: 1, needsAttention: 1, rebooked: 1,
    });
    expect(kpis(state, new Date('2026-12-07T13:00:00Z')).activeDisruptions).toBe(0);
  });

  it('puts the most urgent bookings first', () => {
    expect(visibleBookings(state, 'all', null, '', 10).rows.map((b) => b.bookingId)).toEqual(['FAILED', 'WAIT', 'RUN', 'DONE']);
  });

  it('filters by status, disruption and search, and reports the total beyond the limit', () => {
    expect(visibleBookings(state, 'approval', null, '', 10).rows.map((b) => b.bookingId)).toEqual(['WAIT']);
    expect(visibleBookings(state, 'all', 'LOC:BCN', '', 10).rows.map((b) => b.bookingId)).toEqual(['WAIT']);
    expect(visibleBookings(state, 'all', null, 'grace', 10).rows.map((b) => b.bookingId)).toEqual(['FAILED']);
    expect(visibleBookings(state, 'all', null, '', 2)).toMatchObject({ total: 4 });
  });

  it('lists a booking\'s sagas newest first', () => {
    expect(sagasOf(state, 'RUN').map((s) => s.sagaId)).toEqual(['s2', 's1']);
  });
});
