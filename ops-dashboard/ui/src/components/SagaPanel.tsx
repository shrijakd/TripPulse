import { useState } from 'react';
import * as api from '../api';
import { cls, label, time } from '../format';
import { availableActions, retryHint } from '../permissions';
import type { BookingView, OverrideAction, SagaView, Session } from '../types';

/** One booking's sagas, newest first, with the overrides the signed-in person may use. */
export function SagaPanel(props: {
  booking: BookingView;
  sagas: SagaView[];
  session: Session;
  onClose: () => void;
  onAuthLost: (reason?: string) => void;
}) {
  const { booking } = props;
  return (
    <aside className="panel" aria-label={`Booking ${booking.bookingId}`}>
      <div className="panel-head">
        <div>
          <h2 className="mono">{booking.bookingId}</h2>
          <p className="muted">
            {booking.customer ?? 'Unknown customer'}
            {booking.language ? ` · ${booking.language}` : ''} · {label(booking.disruptionType)} on{' '}
            <span className="mono">{booking.impactKey}</span> · {booking.affectedItems} items affected
          </p>
        </div>
        <button className="link" onClick={props.onClose} aria-label="Close">
          Close
        </button>
      </div>
      {props.sagas.length === 0 && <p className="empty">No saga yet: the orchestrator has not picked this booking up.</p>}
      {props.sagas.map((saga) => (
        <SagaCard key={saga.sagaId} saga={saga} session={props.session} onAuthLost={props.onAuthLost} />
      ))}
      {booking.latestMessage && <MessageCard messageId={booking.latestMessage.messageId} session={props.session} />}
    </aside>
  );
}

function SagaCard({ saga, session, onAuthLost }: { saga: SagaView; session: Session; onAuthLost: (r?: string) => void }) {
  const [note, setNote] = useState('');
  const [busy, setBusy] = useState<OverrideAction | null>(null);
  const [result, setResult] = useState<{ ok: boolean; text: string } | null>(null);
  const actions = availableActions(saga, session.user);
  const hint = retryHint(saga, session.user);

  async function act(action: OverrideAction) {
    setBusy(action);
    setResult(null);
    try {
      await api.override(session.token, saga.sagaId, action, note);
      setResult({ ok: true, text: `${label(action)} sent. The live view will follow.` });
      setNote('');
    } catch (e) {
      if (e instanceof api.ApiError && e.status === 401) {
        onAuthLost('Your session has ended. Please sign in again.');
        return;
      }
      setResult({ ok: false, text: e instanceof Error ? e.message : 'Request failed' });
    } finally {
      setBusy(null);
    }
  }

  return (
    <section className={`saga${saga.supersededBy ? ' superseded' : ''}`}>
      <div className="saga-head">
        <span className={`badge status-${cls(saga.status)}`}>{label(saga.status) || 'Unknown'}</span>
        <span className="mono small">{saga.sagaId}</span>
        {saga.outcome && <span className={`badge outcome-${cls(saga.outcome)}`}>{label(saga.outcome)}</span>}
      </div>
      {saga.failureReason && (
        <p className="error small">
          Failed at {label(saga.failedStep)}: {saga.failureReason}
        </p>
      )}
      {saga.supersededBy && <p className="muted small">Retried as {saga.supersededBy}.</p>}
      <ol className="timeline">
        {saga.timeline.map((t) => (
          <li key={t.sequence} className={`step-${cls(t.stepStatus)}`}>
            <span className="mono small">{time(t.at)}</span>
            <span>
              {label(t.step)} <strong>{label(t.stepStatus)}</strong>
              {t.attempt > 1 && <span className="muted"> (attempt {t.attempt})</span>}
            </span>
            {t.detail && <span className="muted small block">{t.detail}</span>}
          </li>
        ))}
      </ol>
      {actions.length > 0 && (
        <div className="actions">
          <textarea
            placeholder={actions.includes('reject') ? 'Note (the reason, for a rejection)' : 'Note (optional)'}
            maxLength={500}
            value={note}
            onChange={(e) => setNote(e.target.value)}
            rows={2}
          />
          <div className="buttons">
            {actions.map((action) => (
              <button
                key={action}
                className={action === 'reject' ? 'danger' : 'primary'}
                disabled={busy != null}
                onClick={() => act(action)}
              >
                {busy === action ? '…' : label(action)}
              </button>
            ))}
          </div>
        </div>
      )}
      {hint && actions.length === 0 && saga.retryPolicy !== 'NOT_RETRYABLE' && <p className="muted small">{hint}</p>}
      {result && <p className={result.ok ? 'ok small' : 'error small'}>{result.text}</p>}
    </section>
  );
}

function MessageCard({ messageId, session }: { messageId: string; session: Session }) {
  const [detail, setDetail] = useState<api.MessageDetail | null>(null);
  const [error, setError] = useState<string | null>(null);

  async function load() {
    try {
      setDetail(await api.message(session.token, messageId));
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Could not load the message');
    }
  }

  return (
    <section className="message">
      <div className="card-title">Customer message</div>
      {!detail && !error && (
        <button className="link" onClick={load}>
          Show message and agent summary
        </button>
      )}
      {error && <p className="error small">{error}</p>}
      {detail && (
        <>
          <p className="muted small">
            {detail.generationMode === 'LLM' ? 'Written by Claude, checked by guardrails' : 'Template'}
            {detail.fallbackReason ? ` (${detail.fallbackReason})` : ''}
          </p>
          <h3>{detail.customerMessage?.subject}</h3>
          <pre className="message-body">{detail.customerMessage?.body}</pre>
          <h3>{detail.agentSummary?.headline}</h3>
          <p>{detail.agentSummary?.summary}</p>
          {detail.agentSummary?.recommendedActions?.length ? (
            <ul>
              {detail.agentSummary.recommendedActions.map((a) => (
                <li key={a}>{a}</li>
              ))}
            </ul>
          ) : null}
        </>
      )}
    </section>
  );
}
