import {Link, useLocation, useNavigate} from 'react-router-dom';
import {useLoginReturn} from '../context/LoginReturnContext';
import {loginReturnPath} from '../lib/loginReturn';

export default function LoginLink({to = '/login', state, onClick, children, ...props}) {
  const location = useLocation(), navigate = useNavigate(), {prepare} = useLoginReturn();
  const from = loginReturnPath(state?.from ?? (location.pathname + location.search + location.hash));
  return <Link {...props} to={to} state={{...state, from}} onClick={event => {
    onClick?.(event);
    if (event.defaultPrevented || event.button !== 0 || event.metaKey || event.ctrlKey || event.altKey || event.shiftKey
        || (props.target && props.target !== '_self')) return;
    event.preventDefault();
    const next = prepare(from);
    if (next) navigate(to, {state: {...state, ...next}});
  }}>{children}</Link>;
}
