import { ago, cls, label } from '../format';
import type { DisruptionView } from '../types';

export function DisruptionList({
  disruptions,
  selectedKey,
  onSelect,
  now,
}: {
  disruptions: DisruptionView[];
  selectedKey: string | null;
  onSelect: (key: string | null) => void;
  now: Date;
}) {
  return (
    <div className="card">
      <div className="card-title">
        Disruptions
        <span className="muted small">{disruptions.length}</span>
      </div>
      {disruptions.length === 0 ? (
        <p className="empty">No disruptions in the last 24 hours. Start a scenario from the simulator.</p>
      ) : (
        <ul className="disruptions">
          {disruptions.map((d) => {
            const ended = d.windowEnd != null && new Date(d.windowEnd) < now;
            return (
              <li key={d.key}>
                <button
                  className={`disruption-row${d.key === selectedKey ? ' selected' : ''}${ended ? ' ended' : ''}`}
                  onClick={() => onSelect(d.key === selectedKey ? null : d.key)}
                >
                  <span className={`badge level-${cls(d.alertLevel)}`}>{d.alertLevel}</span>
                  <span className="disruption-main">
                    <strong>{label(d.type)}</strong> <span className="mono">{d.key}</span>
                    <span className="muted small block">{d.description}</span>
                  </span>
                  <span className="disruption-side">
                    <strong>{d.affectedBookings}</strong> bookings
                    <span className="muted small block">
                      {d.alertCount > 1 ? `${d.alertCount} alerts · ` : ''}
                      {ended ? 'ended' : ago(d.lastAlertAt, now)}
                    </span>
                  </span>
                </button>
              </li>
            );
          })}
        </ul>
      )}
    </div>
  );
}
