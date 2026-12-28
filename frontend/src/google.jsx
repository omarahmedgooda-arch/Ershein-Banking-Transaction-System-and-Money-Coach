import { useEffect, useRef, useState } from 'react';
import { get } from './api';
import { appCanSignIn, onAppCredential, openGoogleInBrowser } from './appLogin';
import { isNative } from './native';
import { useL, usePrefs } from './prefs';

let config; // asked once per visit
export const serverConfig = () => {
  config = config || get('/api/config').catch((e) => { config = undefined; throw e; });
  return config;
};

/** The server's Google client id: undefined while asking, '' when Google sign-in is off. */
export function useGoogleId() {
  const [id, setId] = useState(undefined);
  useEffect(() => { serverConfig().then((c) => setId(c.googleClientId || '')).catch(() => setId('')); }, []);
  return id;
}

let script;
const loadGoogle = () => {
  script = script || new Promise((resolve, reject) => {
    const s = document.createElement('script');
    s.src = 'https://accounts.google.com/gsi/client';
    s.async = true;
    s.onload = () => resolve(window.google);
    s.onerror = () => { script = undefined; s.remove(); reject(new Error('google')); };
    document.head.appendChild(s);
  });
  return script;
};

// Google keeps one callback for the page, so it always goes to the button that is on screen now.
let current = () => {};
let ready = '';

/** Google's own button. onCredential gets the signed ID token; the server checks it. */
export function GoogleButton({ clientId, onCredential, text = 'continue_with' }) {
  const L = useL();
  const { dark } = usePrefs();
  const box = useRef(null);
  const [failed, setFailed] = useState(false);
  const [tryNo, setTryNo] = useState(0);
  const handler = useRef(onCredential);
  handler.current = onCredential;

  useEffect(() => {
    if (!clientId || isNative()) return undefined;
    let gone = false;
    const mine = (r) => handler.current(r.credential);
    current = mine;
    loadGoogle().then((google) => {
      if (gone || !box.current) return;
      if (ready !== clientId) {
        google.accounts.id.initialize({ client_id: clientId, callback: (r) => current(r), ux_mode: 'popup', auto_select: false });
        ready = clientId;
      }
      box.current.replaceChildren();
      google.accounts.id.renderButton(box.current, {
        type: 'standard', theme: dark ? 'filled_black' : 'outline', size: 'large', shape: 'pill', text,
        logo_alignment: 'center', locale: L('en', 'ar'), width: Math.min(360, Math.max(220, box.current.parentElement.clientWidth || 320)),
      });
      setFailed(false);
    }).catch(() => { if (!gone) setFailed(true); });
    return () => { gone = true; if (current === mine) current = () => {}; };
  }, [clientId, dark, text, tryNo]); // eslint-disable-line react-hooks/exhaustive-deps

  if (isNative()) return <AppGoogleButton onCredential={(c) => handler.current(c)} />;
  return (
    <div className="stack" style={{ alignItems: 'center', width: '100%' }} data-testid="google-button">
      <div ref={box} style={{ minHeight: 44, display: failed ? 'none' : 'block', colorScheme: 'light' }} />
      {failed && (
        <>
          <p className="small error-text" role="alert">{L("Couldn't load Google. Check your connection or ad blocker.", 'زرار جوجل ماحملش. اتأكد من النت أو من مانع الإعلانات.')}</p>
          <button type="button" className="btn sm" onClick={() => { setFailed(false); setTryNo((n) => n + 1); }}>{L('Try again', 'جرّب تاني')}</button>
        </>
      )}
    </div>
  );
}

const APK = 'https://github.com/omarahmedgooda-arch/Ershein-Banking-Transaction-System-and-Money-Coach/releases/download/android-latest/ershein.apk';

/** In the Android app the phone's browser does the Google part, then the app opens again. */
function AppGoogleButton({ onCredential }) {
  const L = useL();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const handler = useRef(onCredential);
  handler.current = onCredential;
  useEffect(() => onAppCredential((credential, e) => {
    setBusy(false);
    if (e) setError(e.message); else handler.current(credential);
  }), []);

  if (!appCanSignIn()) {
    return (
      <div className="stack" style={{ alignItems: 'center', textAlign: 'center' }} data-testid="app-update">
        <p className="small muted">{L('This version of the app is old. Remove it, then install the new one to continue with Google.',
          'نسخة التطبيق دي قديمة. امسحها وسطّب الجديدة علشان تكمّل بجوجل.')}</p>
        <a className="btn primary" href={APK} target="_blank" rel="noreferrer">{L('Download the new version', 'حمّل النسخة الجديدة')}</a>
      </div>
    );
  }
  const open = async () => {
    setBusy(true); setError('');
    try { await openGoogleInBrowser(L('en', 'ar')); } catch (e) { setError(e.message); } finally { setTimeout(() => setBusy(false), 1500); }
  };
  return (
    <div className="stack" style={{ alignItems: 'center', width: '100%' }} data-testid="google-button">
      <button type="button" className="google-app-btn" disabled={busy} onClick={open}>
        <svg width="20" height="20" viewBox="0 0 48 48" aria-hidden="true">
          <path fill="#EA4335" d="M24 9.5c3.54 0 6.71 1.22 9.21 3.6l6.85-6.85C35.9 2.38 30.47 0 24 0 14.62 0 6.51 5.38 2.56 13.22l7.98 6.19C12.43 13.72 17.74 9.5 24 9.5z" />
          <path fill="#4285F4" d="M46.98 24.55c0-1.57-.15-3.09-.38-4.55H24v9.02h12.94c-.58 2.96-2.26 5.48-4.78 7.18l7.73 6c4.51-4.18 7.09-10.36 7.09-17.65z" />
          <path fill="#FBBC05" d="M10.53 28.59c-.48-1.45-.76-2.99-.76-4.59s.27-3.14.76-4.59l-7.98-6.19C.92 16.46 0 20.12 0 24c0 3.88.92 7.54 2.56 10.78l7.97-6.19z" />
          <path fill="#34A853" d="M24 48c6.48 0 11.93-2.13 15.89-5.81l-7.73-6c-2.15 1.45-4.92 2.3-8.16 2.3-6.26 0-11.57-4.22-13.47-9.91l-7.98 6.19C6.51 42.62 14.62 48 24 48z" />
        </svg>
        {L('Continue with Google', 'المتابعة باستخدام Google')}
      </button>
      {error && <p className="small error-text" role="alert">{error}</p>}
    </div>
  );
}
