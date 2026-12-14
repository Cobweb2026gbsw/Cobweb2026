import {useCallback,useEffect,useRef,useState} from 'react';
import {api,getSessionEpoch} from './api';
import {useAuth} from '../context/AuthContext';

// 화면·계정 전환에서 이전 응답이 새 화면의 개인 자료를 덮어쓰지 못하게 합니다.
export default function useApiData(path, {keepOnReload = false} = {}) {
  const {epoch} = useAuth();
  const [revision, setRevision] = useState(0);
  const empty = {data:null, error:'', refreshError:'', loading:Boolean(path), path, epoch};
  const [state, setState] = useState(empty);
  useEffect(() => {
    const controller = new AbortController();
    const retain = previous => keepOnReload && previous.path === path && previous.epoch === epoch && previous.data != null;
    setState(previous => retain(previous) ? {...previous, refreshError:''} : empty);
    if (path) api(path, 'GET', null, {signal:controller.signal}).then(data => {
      if (!controller.signal.aborted) setState({...empty, data, loading:false, settled:revision});
    }).catch(error => {
      if (!controller.signal.aborted && !error.stale && error.name !== 'AbortError') {
        setState(previous => retain(previous) ? {...previous, refreshError:error.message, settled:revision}
          : {...empty, error:error.message, loading:false});
      }
    });
    return () => controller.abort();
  }, [path, epoch, revision, keepOnReload]);
  const visible = state.path === path && state.epoch === epoch ? state : empty;
  return {...visible, reload:useCallback(() => setRevision(value => value + 1), [])};
}
export function useMutationGuard(...dependencies){
  const generation=useRef(0);
  useEffect(()=>{generation.current++;return()=>{generation.current++;};},dependencies);
  return ()=>{const start=generation.current,session=getSessionEpoch();return()=>generation.current===start&&getSessionEpoch()===session;};
}
