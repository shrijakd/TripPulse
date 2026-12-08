import { Client, type IFrame, type IMessage } from '@stomp/stompjs';
import * as api from './api';
import type { LiveEvent } from './store';
import type { OpsDelta } from './types';

export interface LiveCallbacks {
  dispatch: (event: LiveEvent) => void;
  /** The server refused the token (expired or invalid): the person has to sign in again. */
  onAuthLost: () => void;
  onError: (message: string) => void;
}

/**
 * The live feed: STOMP over a native WebSocket on the same origin. On every (re)connection it
 * subscribes first, then loads the snapshot, as the protocol in store.ts requires. stompjs
 * reconnects by itself after a drop; a refusal of the token stops it.
 */
export function connectLive(token: string, callbacks: LiveCallbacks): () => void {
  const scheme = window.location.protocol === 'https:' ? 'wss' : 'ws';
  let stopped = false;

  const client = new Client({
    brokerURL: `${scheme}://${window.location.host}/ws`,
    connectHeaders: { Authorization: `Bearer ${token}` },
    heartbeatIncoming: 10_000,
    heartbeatOutgoing: 10_000,
    reconnectDelay: 3_000,
  });

  const loadSnapshot = async () => {
    try {
      callbacks.dispatch({ type: 'snapshot', snapshot: await api.snapshot(token) });
    } catch (e) {
      if (e instanceof api.ApiError && e.status === 401) {
        stop();
        callbacks.onAuthLost();
      } else {
        callbacks.onError(e instanceof Error ? e.message : 'Could not load the live view');
      }
    }
  };

  client.onConnect = () => {
    client.subscribe('/topic/ops', (message: IMessage) => {
      callbacks.dispatch({ type: 'delta', delta: JSON.parse(message.body) as OpsDelta });
    });
    callbacks.dispatch({ type: 'subscribed' });
    void loadSnapshot();
  };

  client.onStompError = (frame: IFrame) => {
    const why = frame.headers['message'] ?? '';
    if (/token|bearer|role|connected/i.test(why)) {
      stop();
      callbacks.onAuthLost();
    } else {
      callbacks.onError(why || 'Live feed error');
    }
  };

  client.onWebSocketClose = (event: CloseEvent) => {
    if (stopped) return;
    if (event.code === 4401) {
      stop();
      callbacks.onAuthLost();
      return;
    }
    callbacks.dispatch({ type: 'connecting' });
  };

  function stop() {
    stopped = true;
    void client.deactivate();
  }

  callbacks.dispatch({ type: 'connecting' });
  client.activate();
  return stop;
}

/** Re-fetches the snapshot after a gap, without dropping the socket. */
export async function resync(token: string, dispatch: (event: LiveEvent) => void): Promise<void> {
  dispatch({ type: 'subscribed' });
  dispatch({ type: 'snapshot', snapshot: await api.snapshot(token) });
}
