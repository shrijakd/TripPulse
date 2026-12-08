import { AIRPORTS, project, radiusFor, VIEW } from '../geo';
import { cls, label } from '../format';
import type { DisruptionView } from '../types';

/** A schematic of the demo network: airports, and each disruption drawn where it happens. */
export function NetworkMap({
  disruptions,
  selectedKey,
  onSelect,
}: {
  disruptions: DisruptionView[];
  selectedKey: string | null;
  onSelect: (key: string | null) => void;
}) {
  const drawn = disruptions.filter((d) => d.places.length > 0);
  return (
    <div className="card map-card">
      <div className="card-title">
        Network
        <span className="muted small">{drawn.length} on the map</span>
      </div>
      <svg className="map" viewBox={`0 0 ${VIEW.width} ${VIEW.height}`} role="img" aria-label="Disruptions on the network map">
        <rect className="map-sea" width={VIEW.width} height={VIEW.height} rx="10" />
        {AIRPORTS.map((a) => {
          const p = project(a);
          return (
            <g key={a.code} className="airport">
              <circle cx={p.x} cy={p.y} r="3" />
              <text x={p.x + 6} y={p.y + 4}>
                {a.code}
              </text>
            </g>
          );
        })}
        {drawn.map((d) => {
          const points = d.places.map(project);
          const first = points[0]!;
          const selected = d.key === selectedKey;
          const className = `disruption level-${cls(d.alertLevel)}${selected ? ' selected' : ''}`;
          const title = `${label(d.type)} · ${d.key} · ${d.alertLevel} · ${d.affectedBookings} bookings`;
          return (
            <g key={d.key} className={className} onClick={() => onSelect(selected ? null : d.key)}>
              <title>{title}</title>
              {points.length > 1 && (
                <line className="route" x1={first.x} y1={first.y} x2={points[1]!.x} y2={points[1]!.y} />
              )}
              {points.map((p, i) => (
                <circle key={i} className="marker" cx={p.x} cy={p.y} r={radiusFor(d.affectedBookings)} />
              ))}
            </g>
          );
        })}
      </svg>
    </div>
  );
}
