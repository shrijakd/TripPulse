import { ago, cls, label } from '../format';
import type { BookingFilter } from '../store';
import type { BookingView } from '../types';

const FILTERS: { value: BookingFilter; label: string }[] = [
  { value: 'all', label: 'All' },
  { value: 'attention', label: 'Needs attention' },
  { value: 'approval', label: 'Awaiting approval' },
  { value: 'inflight', label: 'In flight' },
  { value: 'done', label: 'Finished' },
];

export function BookingTable(props: {
  rows: BookingView[];
  total: number;
  limit: number;
  filter: BookingFilter;
  onFilter: (f: BookingFilter) => void;
  disruptionKey: string | null;
  onClearDisruption: () => void;
  query: string;
  onQuery: (q: string) => void;
  selected: string | null;
  onSelect: (bookingId: string) => void;
  now: Date;
}) {
  return (
    <div className="card bookings-card">
      <div className="card-title">
        Affected bookings
        <span className="muted small">
          {props.total > props.rows.length ? `${props.rows.length} of ${props.total}` : props.total}
        </span>
      </div>
      <div className="toolbar">
        <div className="chips" role="tablist">
          {FILTERS.map((f) => (
            <button
              key={f.value}
              role="tab"
              aria-selected={props.filter === f.value}
              className={`chip${props.filter === f.value ? ' active' : ''}`}
              onClick={() => props.onFilter(f.value)}
            >
              {f.label}
            </button>
          ))}
        </div>
        <input
          className="search"
          placeholder="Booking or customer"
          value={props.query}
          onChange={(e) => props.onQuery(e.target.value)}
          aria-label="Search bookings"
        />
      </div>
      {props.disruptionKey && (
        <div className="filter-note">
          Showing bookings hit by <span className="mono">{props.disruptionKey}</span>
          <button className="link" onClick={props.onClearDisruption}>
            Show all
          </button>
        </div>
      )}
      <div className="table-wrap">
        <table className="bookings">
          <thead>
            <tr>
              <th>Booking</th>
              <th>Customer</th>
              <th>Disruption</th>
              <th>Severity</th>
              <th>Saga</th>
              <th>Step</th>
              <th>Message</th>
              <th>Updated</th>
            </tr>
          </thead>
          <tbody>
            {props.rows.map((b) => (
              <tr
                key={b.bookingId}
                className={b.bookingId === props.selected ? 'selected' : undefined}
                onClick={() => props.onSelect(b.bookingId)}
                tabIndex={0}
                onKeyDown={(e) => e.key === 'Enter' && props.onSelect(b.bookingId)}
              >
                <td className="mono">{b.bookingId}</td>
                <td>{b.customer ?? '—'}</td>
                <td>{label(b.disruptionType) || '—'}</td>
                <td>
                  {b.severityBand && (
                    <span className={`badge level-${cls(b.severityBand)}`}>
                      {b.severityBand} {b.severityScore}
                    </span>
                  )}
                </td>
                <td>
                  <span className={`badge status-${cls(b.sagaStatus)}`}>{label(b.sagaStatus) || 'Waiting'}</span>
                  {b.sagaCount > 1 && <span className="muted small"> ×{b.sagaCount}</span>}
                </td>
                <td>{label(b.step)}</td>
                <td>
                  {b.latestMessage && (
                    <span className={`badge mode-${cls(b.latestMessage.mode)}`}>
                      {b.latestMessage.mode === 'LLM' ? 'AI' : 'Template'}
                    </span>
                  )}
                </td>
                <td className="muted">{ago(b.updatedAt, props.now)}</td>
              </tr>
            ))}
            {props.rows.length === 0 && (
              <tr>
                <td colSpan={8} className="empty">
                  Nothing here right now.
                </td>
              </tr>
            )}
          </tbody>
        </table>
      </div>
    </div>
  );
}
