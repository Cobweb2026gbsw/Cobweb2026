import { useEffect, useRef, useState } from "react";
import { Link, useLocation, useNavigate } from "react-router-dom";
import { useAuth } from "../context/AuthContext";
import { api, isStale, waitForSessionCookies } from "../lib/api";
import {httpsLoginUrl, requiresHttpsLogin} from '../lib/loginTransport.js';
import {loginReturnPath, oauthReturnPath, rememberOAuthReturn} from '../lib/loginReturn.js';
import {navigateOAuth} from '../lib/oauthTransport.js';
import ThemeToggle from "../components/ThemeToggle";
import { advanceOnEnter, useProgressiveFields } from '../lib/useProgressiveFields.js';
import "./Login.css";
import '../components/AuthProgressive.css';

function SocialLoginButton({ provider, name, file, disabled, onLogin }) {
  const [failedFile, setFailedFile] = useState(null);
  const label = `${name} 로그인`;
  const showText = failedFile === file;
  return (
    <button
      type="button"
      aria-label={label}
      title={label}
      className={showText ? "login-social-fallback" : undefined}
      disabled={disabled}
      onClick={() => onLogin(provider)}
    >
      {showText ? label : (
        <img
          key={file}
          className={`login-social-${provider}`}
          src={`${import.meta.env?.BASE_URL ?? "/"}assets/oauth/${file}`}
          alt=""
          width="48"
          height="48"
          onError={() => setFailedFile(file)}
        />
      )}
    </button>
  );
}

export default function Login({ dark, setDark }) {
  const navigate = useNavigate(), location = useLocation();
  const { login, user, loading: authLoading, sessionNotice } = useAuth();
  const [username, setUsername] = useState(""), [password, setPassword] = useState("");
  const [error, setError] = useState(""), [busy, setBusy] = useState(false);
  const [rememberMe, setRememberMe] = useState(false), [secureLoginUrl, setSecureLoginUrl] = useState(null);
  const { step, inputs, reveal } = useProgressiveFields(['username', 'password']);
  const insecureLogin = requiresHttpsLogin(window.location);
  const oauthErrors = new URLSearchParams(location.search).getAll("oauthError");
  const oauthNotice = oauthErrors.length === 1 && oauthErrors[0] === "account-conflict"
    ? "이미 등록된 이메일입니다. 처음 가입할 때 사용한 방식으로 로그인해 주세요. 아이디와 비밀번호로 가입했다면 비밀번호 찾기를 이용할 수 있어요."
    : "";
  const loginNotice = error || sessionNotice || oauthNotice;
  const active = useRef(true);
  useEffect(() => { active.current = true; return () => { active.current = false; }; }, []);
  useEffect(() => {
    if (!insecureLogin) return;
    const controller = new AbortController();
    api('/api/auth/login-options', 'GET', null, {signal: controller.signal})
      .then(options => { if (active.current) setSecureLoginUrl(httpsLoginUrl(window.location, options?.httpsPort)); })
      .catch(() => {}); // 설정 조회가 실패해도 평문 로그인은 허용하지 않습니다.
    return () => controller.abort();
  }, [insecureLogin]);
  const from = loginReturnPath(location.state?.from) || (oauthNotice ? oauthReturnPath() : null);
  const returnState = from ? {from} : null;
  const destination = from || "/dashboard";
  useEffect(() => { if (user && !authLoading) { rememberOAuthReturn(null); navigate(destination, { replace: true }); } }, [user, authLoading, destination, navigate]);
  const next = () => {
    if (authLoading || busy) return;
    if (!username.trim()) { setError('아이디를 입력해 주세요.'); inputs.current.username?.focus(); return; }
    setError('');
    reveal('password');
  };
  const submit = async (event) => {
    event?.preventDefault();
    if (authLoading || busy) return;
    if (step === 0) { next(); return; }
    if (insecureLogin) { setError('IP 주소에서는 HTTPS로 접속해야 로그인 상태를 유지할 수 있습니다. HTTPS 주소로 이동해 주세요.'); return; }
    if (!username.trim() || !password) { setError("아이디와 비밀번호를 입력해 주세요."); return; }
    setBusy(true); setError("");
    try {
      const authenticated = await login({ username: username.trim(), password, rememberMe });
      if (authenticated && active.current) { setPassword(""); rememberOAuthReturn(null); navigate(destination, { replace: true }); }
    } catch (failure) { if (active.current && !isStale(failure)) setError(failure.message); }
    finally { if (active.current) setBusy(false); }
  };
  const oauth = async (provider) => {
    if (authLoading || busy) return;
    if (insecureLogin) { setError('소셜 로그인도 HTTPS 주소에서 진행해 주세요.'); return; }
    setBusy(true); setError("");
    try {
      await waitForSessionCookies();
      const result = await api("/api/auth/oauth/" + provider + "/authorize-url");
      // 쿠키 호스트가 다른 경우 서버는 제공자 대신 canonical /start 주소를 줍니다.
      // fetch로 따라가지 않고 최상위 이동해야 그 호스트에서 HttpOnly state를 발급할 수 있습니다.
      if (active.current) {
        rememberOAuthReturn(from);
        navigateOAuth(result?.authorizeUrl);
      }
    } catch (failure) { if (active.current && !isStale(failure)) { setError(failure.message); setBusy(false); } }
  };
  return <div className={"LoginPage " + (dark ? "dark" : "light")}>
    <ThemeToggle dark={dark} setDark={setDark} />
    <form className="LoginBox" onSubmit={submit}>
      <h1>로그인</h1>
      <p className="auth-progress" id="login-step-help" role="status">{step === 0 ? '아이디를 입력하고 Enter 또는 다음을 눌러주세요.' : '비밀번호를 입력하고 Enter를 누르면 로그인합니다.'}</p>
      <div className="auth-field">
        <label htmlFor="login-username">아이디</label>
        <input ref={node => { inputs.current.username = node; }} id="login-username" autoFocus autoComplete="username" enterKeyHint="next" aria-describedby="login-step-help" maxLength={16} required value={username} onChange={e => setUsername(e.target.value)} onKeyDown={e => advanceOnEnter(e, next)} />
      </div>
      {step >= 1 && <div className="auth-field auth-field--revealed">
        <label htmlFor="login-password">비밀번호</label>
        <input ref={node => { inputs.current.password = node; }} id="login-password" type="password" autoComplete="current-password" enterKeyHint="go" required value={password} onChange={e => setPassword(e.target.value)} onKeyDown={e => advanceOnEnter(e, () => { if (e.currentTarget.form.reportValidity()) submit(); })} />
        <label className="login-remember" htmlFor="login-remember"><input id="login-remember" type="checkbox" aria-describedby="login-remember-help" checked={rememberMe} onChange={e => setRememberMe(e.target.checked)} disabled={busy || authLoading} />로그인 유지</label>
        <small id="login-remember-help" className="login-remember-help">일반 로그인에 적용됩니다.</small>
      </div>}
      {insecureLogin && <p className="login-transport" role="status">IP 주소에서는 HTTPS 접속이 필요합니다. {secureLoginUrl ? <a href={secureLoginUrl}>HTTPS로 로그인하기</a> : '서버의 HTTPS 주소로 다시 접속해 주세요.'}</p>}
      <p className="login-links"><Link to="/signup" state={returnState}>회원가입</Link><Link to="/password-reset" state={returnState}>비밀번호 찾기</Link></p>
      {loginNotice && <p className="login-error" role="alert">{loginNotice}</p>}
      <button type="submit" disabled={busy || authLoading}>{busy ? "로그인 중…" : authLoading ? "로그인 상태 확인 중…" : step === 0 ? "다음" : "로그인"}</button>
      <div className="login-social" role="group" aria-label="소셜 로그인">
        <SocialLoginButton provider="google" name="Google" file={dark ? "google-dark.svg" : "google-light.svg"} disabled={busy || authLoading} onLogin={oauth} />
        <SocialLoginButton provider="github" name="GitHub" file="github.svg" disabled={busy || authLoading} onLogin={oauth} />
        <SocialLoginButton provider="naver" name="네이버" file={dark ? "naver-dark.png" : "naver-light.png"} disabled={busy || authLoading} onLogin={oauth} />
      </div>
      <p className="login-help">가입할 때 사용한 방식으로 로그인해 주세요. 네이버는 기존에 연결한 계정만 사용할 수 있어요.</p>
      <p className="login-logo"><Link to="/">CobWeb</Link></p>
    </form>
  </div>;
}
