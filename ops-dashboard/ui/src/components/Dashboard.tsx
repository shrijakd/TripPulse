import { useEffect, useMemo, useReducer, useState } from 'react';
import { connectLive, resync } from '../live';
import { initialState, kpis, reduce, sagasOf, type BookingFilter, visibleBookings } from '../store';
import type { Session } from '../types';
import { BookingTable } from './BookingTable';
import { DisruptionList } from './DisruptionList';
import { Header } from './Header';
import { KpiBar } from './KpiBar';
import { NetworkMap } from './NetworkMap';
import { SagaPanel } from './SagaPanel';

const ROW_LIMIT = 200;

export function Dashboard({ session, onSignOut }: { session: Session; onSignOut: (reason?: string) => void }) {
  const [state, dispatch] = useReducer(reduce, initialState);
  const [error, setError] = useState<string | null>(null);
  const [filter, setFilter] = useState<BookingFilter>('all');
  const [disruptionKey, setDisruptionKey] = useState<string | null>(null);
  const [query, setQuery] = useState('');
  const [selected, setSelected] = useState<string | null>(null);
  const [now, setNow] = useState(() => new Date());

  // The live feed, for as long as this session lasts.
  useEffect(() => {
    return connectLive(session.token, {
      dispatch,
      onAuthLost: () => onSignOut('Your session has ended. Please sign in again.'),
      onError: setError,
    });
  }, [session.token, onSignOut]);

  // A gap in versions: load a fresh snapshot over the same socket.
  useEffect(() => {
    if (state.phase === 'resync') {
      resync(session.token, dispatch).catch(() => setError('Could not reload the live view'));
    }
  }, [state.phase, session.token]);

  // Sign out when the token expires, and keep relative times fresh.
  useEffect(() => {
    const remaining = new Date(session.expiresAt).getTime() - Date.now();
    const expiry = window.setTimeout(() => onSignOut('Your session has expired. Please sign in again.'), Math.max(0, remaining));
    const tick = window.setInterval(() => setNow(new Date()), 5_000);
    return () => {
      window.clearTimeout(expiry);
      window.clearInterval(tick);
    };
  }, [session.expiresAt, onSignOut]);

  const figures = useMemo(() => kpis(state, now), [state, now]);
  const disruptions = useMemo(
    () => [...state.disruptions.values()].sort((a, b) => (b.lastAlertAt ?? '').localeCompare(a.lastAlertAt ?? '')),
    [state.disruptions],
  );
  const bookings = useMemo(
    () => visibleBookings(state, filter, disruptionKey, query, ROW_LIMIT),
    [state, filter, disruptionKey, query],
  );
  const booking = selected ? state.bookings.get(selected) ?? null : null;
  const sagas = useMemo(() => (selected ? sagasOf(state, selected) : []), [state, selected]);

  return (
    <div className="app">
      <Header
        user={session.user}
        phase={state.phase}
        version={state.version}
        updatedAt={state.updatedAt}
        now={now}
        onSignOut={() => onSignOut()}
      />
      {error && (
        <div className="banner error" role="alert">
          {error}
          <button className="link" onClick={() => setError(null)}>
            Dismiss
          </button>
        </div>
      )}
      <KpiBar kpis={figures} filter={filter} onFilter={setFilter} />
      <div className="layout">
        <section className="left">
          <NetworkMap disruptions={disruptions} selectedKey={disruptionKey} onSelect={setDisruptionKey} />
          <DisruptionList disruptions={disruptions} selectedKey={disruptionKey} onSelect={setDisruptionKey} now={now} />
        </section>
        <section className="right">
          <BookingTable
            rows={bookings.rows}
            total={bookings.total}
            limit={ROW_LIMIT}
            filter={filter}
            onFilter={setFilter}
            disruptionKey={disruptionKey}
            onClearDisruption={() => setDisruptionKey(null)}
            query={query}
            onQuery={setQuery}
            selected={selected}
            onSelect={setSelected}
            now={now}
          />
        </section>
      </div>
      {booking && (
        <SagaPanel booking={booking} sagas={sagas} session={session} onClose={() => setSelected(null)} onAuthLost={onSignOut} />
      )}
    </div>
  );
}
