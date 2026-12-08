import { useCallback, useState } from 'react';
import { Dashboard } from './components/Dashboard';
import { LoginForm } from './components/LoginForm';
import { clearSession, loadSession, saveSession } from './session';
import type { Session } from './types';

export function App() {
  const [session, setSession] = useState<Session | null>(() => loadSession());
  const [notice, setNotice] = useState<string | null>(null);

  const signIn = useCallback((s: Session) => {
    saveSession(s);
    setNotice(null);
    setSession(s);
  }, []);

  const signOut = useCallback((reason?: string) => {
    clearSession();
    setNotice(reason ?? null);
    setSession(null);
  }, []);

  return session ? (
    <Dashboard session={session} onSignOut={signOut} />
  ) : (
    <LoginForm onSignedIn={signIn} notice={notice} />
  );
}
