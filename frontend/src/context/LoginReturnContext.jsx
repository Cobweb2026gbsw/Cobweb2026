import {createContext, useCallback, useContext, useLayoutEffect, useMemo, useRef} from 'react';
import {loginReturnPath} from '../lib/loginReturn';

const defaultState = from => ({from: loginReturnPath(from) || undefined});
const LoginReturnContext = createContext({prepare: defaultState, register: () => () => {}});

// The active page can save its work before any login entry point navigates away.
export function LoginReturnProvider({children}) {
  const active = useRef(null);
  const register = useCallback((pathname, prepare) => {
    const entry = {pathname, prepare};
    active.current = entry;
    return () => { if (active.current === entry) active.current = null; };
  }, []);
  const prepare = useCallback((from, options) => {
    const state = defaultState(from);
    if (state.from && active.current?.pathname === new URL(state.from, 'https://cobweb.invalid').pathname) {
      return active.current.prepare(state.from, options);
    }
    return state;
  }, []);
  const value = useMemo(() => ({prepare, register}), [prepare, register]);
  return <LoginReturnContext.Provider value={value}>{children}</LoginReturnContext.Provider>;
}

export const useLoginReturn = () => useContext(LoginReturnContext);

export function useLoginPreparation(pathname, prepare) {
  const {register} = useLoginReturn();
  useLayoutEffect(() => register(pathname, prepare), [register, pathname, prepare]);
}
