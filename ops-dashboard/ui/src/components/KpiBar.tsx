import type { BookingFilter, Kpis } from '../store';

export function KpiBar({ kpis, filter, onFilter }: { kpis: Kpis; filter: BookingFilter; onFilter: (f: BookingFilter) => void }) {
  const items: { label: string; value: number; filter: BookingFilter | null; tone: string }[] = [
    { label: 'Active disruptions', value: kpis.activeDisruptions, filter: null, tone: 'neutral' },
    { label: 'Affected bookings', value: kpis.affectedBookings, filter: 'all', tone: 'neutral' },
    { label: 'Sagas in flight', value: kpis.inFlight, filter: 'inflight', tone: 'info' },
    { label: 'Awaiting approval', value: kpis.awaitingApproval, filter: 'approval', tone: 'warn' },
    { label: 'Needs attention', value: kpis.needsAttention, filter: 'attention', tone: 'bad' },
    { label: 'Rebooked', value: kpis.rebooked, filter: 'done', tone: 'good' },
  ];
  return (
    <div className="kpis">
      {items.map((item) => (
        <button
          key={item.label}
          className={`kpi tone-${item.tone}${item.filter && item.filter === filter ? ' active' : ''}`}
          disabled={item.filter == null}
          onClick={() => item.filter && onFilter(item.filter)}
        >
          <span className="kpi-value">{item.value.toLocaleString()}</span>
          <span className="kpi-label">{item.label}</span>
        </button>
      ))}
    </div>
  );
}
