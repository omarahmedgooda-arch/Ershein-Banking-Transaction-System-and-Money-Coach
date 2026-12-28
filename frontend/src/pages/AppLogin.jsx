import { useEffect, useState } from 'react';
import { Navigate, useSearchParams } from 'react-router-dom';
import { post } from '../api';
import { APP_LINK } from '../appLogin';
import { GoogleButton, useGoogleId } from '../google';
import { isNative } from '../native';
import { useL, usePrefs } from '../prefs';

/** Opened by the Android app in the phone's browser: signs in with Google and goes back to the app. */
export default function AppLogin() {
  const L = useL();
  const { update } = usePrefs();
  const [params] = useSearchParams();
  const googleId = useGoogleId();
  const id = params.get('id');
  const lang = params.get('lang');
  const [link, setLink] = useState('');
  const [error, setError] = useState('');
  useEffect(() => { if (lang === 'ar' || lang === 'en') update({ lang }); }, [lang, update]);

  if (isNative() || !id) return <Navigate to="/login" replace />;

  const done = async (credential) => {
    setError('');
    try {
      const { code } = await post('/api/auth/app/leave', { id, credential });
      const url = `${APP_LINK}?id=${encodeURIComponent(id)}&code=${encodeURIComponent(code)}`;
      setLink(url);
      window.location.href = url; // some browsers wait for a tap: the button below does the same
    } catch (e) { setError(e.message); }
  };

  return (
    <div className="auth stack" style={{ justifyContent: 'center', textAlign: 'center', alignItems: 'center' }} data-testid="app-login">
      <img src={document.documentElement.dataset.theme === 'dark' ? '/ershein-logo-dark.png' : '/ershein-logo.png'} alt="قِرشين Ershein" className="logo-img" />
      {link ? (
        <>
          <h1>{L('Done', 'تمام')}</h1>
          <p className="muted">{L('Go back to the Ershein app to continue.', 'ارجع لتطبيق قرشين علشان تكمّل.')}</p>
          <a className="btn primary block" href={link} data-testid="back-to-app">{L('Back to the app', 'ارجع للتطبيق')}</a>
        </>
      ) : (
        <>
          <h1>{L('Continue in the Ershein app', 'كمّل في تطبيق قرشين')}</h1>
          <p className="muted">{L('Choose your Google account, and the app opens again by itself.', 'اختار حساب جوجل بتاعك، والتطبيق هيفتح تاني لوحده.')}</p>
          <p className="tiny muted">{L('Did you not start this from the app on this phone? Close this page.', 'لو مش إنت اللي فتحت ده من التطبيق على الموبايل ده، اقفل الصفحة.')}</p>
          {error && <p className="error-text" role="alert">{error}</p>}
          <GoogleButton clientId={googleId} onCredential={done} />
        </>
      )}
    </div>
  );
}
