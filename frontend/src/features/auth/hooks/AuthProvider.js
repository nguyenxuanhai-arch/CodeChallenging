import { createContext, useContext, useEffect, useSyncExternalStore } from 'react';
import { authClient } from '../api/authClient';

const AuthContext = createContext(null);

export function AuthProvider({ children, client = authClient }) {
  const state = useSyncExternalStore(client.subscribe, client.getSnapshot);
  useEffect(() => {
    if (!window.name.startsWith('auth-provider-flow-')) client.initialize();
  }, [client]);
  return <AuthContext.Provider value={{ ...state, client }}>{children}</AuthContext.Provider>;
}

export function useAuth() {
  const context = useContext(AuthContext);
  if (!context) throw new Error('AuthProvider is required.');
  return context;
}
