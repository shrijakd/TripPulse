import { ago, cls } from '../format';
import type { LiveState } from '../store';
import type { User } from '../types';

const PHASE_LABEL: Record<LiveState['phase'], string> = {
  connecting: 'Connecting…',
  loading: 'Loading…',
  live: 'Live',
  resync: 'Catching up…',
};

export function Header(props: {
  user: User;
  phase: LiveState['phase'];
  version: number;
  updatedAt: string | null;
  now: Date;
  onSignOut: () => void;
}) {
  const role = props.user.roles.includes('ADMIN') ? 'admin' : 'agent';
  return (
    <header className="header">
      <div className="brand">
        <span className="brand-mark">TripPulse</span> Ops
      </div>
      <div className={`pill phase-${cls(props.phase)}`} aria-live="polite">
        <span className="dot" />
        {PHASE_LABEL[props.phase]}
        {props.phase === 'live' && props.updatedAt && (
          <span className="muted"> · v{props.version} · {ago(props.updatedAt, props.now)}</span>
        )}
      </div>
      <div className="user">
        <span>{props.user.name}</span>
        <span className={`badge role-${role}`}>{role}</span>
        <button className="link" onClick={props.onSignOut}>
          Sign out
        </button>
      </div>
    </header>
  );
}
