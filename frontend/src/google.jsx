import { useEffect, useRef, useState } from 'react';
import { get } from './api';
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

  if (isNative()) {
    return (
      <p className="small muted" style={{ textAlign: 'center' }}>
        {L('Google does not allow signing in inside the app. Open Ershein in your browser to continue with Google.',
          'جوجل مش بيسمح بالدخول من جوه التطبيق. افتح قرشين من المتصفح علشان تكمّل بجوجل.')}
      </p>
    );
  }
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
