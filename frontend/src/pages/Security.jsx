import { useEffect, useState } from 'react';
import QRCode from 'qrcode';
import { Fingerprint, Laptop, Send, ShieldCheck, Smartphone, Trash2 } from 'lucide-react';
import { del, get, post } from '../api';
import { ErrorCard, Skeleton, TopBar, useLoader } from '../components/ui';
import { useToast } from '../components/Toast';
import { dateTime, onlyDigits } from '../format';
import { addDevicePasskey, platformAvailable } from '../passkey';
import { useAuth } from '../auth';
import { openTelegram } from '../telegram';
import { useL } from '../prefs';
import { GoogleButton, useGoogleId } from '../google';

/** Login security: remembered devices, authenticator app, passkeys (Face ID / fingerprint / Windows Hello). */
export default function Security() {
  const L = useL();
  const toast = useToast();
  const { user } = useAuth();
  const sec = useLoader(() => get('/api/me/security'));
  const tg = useLoader(() => get('/api/me/telegram'));
  const [canPasskey, setCanPasskey] = useState(false);
  const [totp, setTotp] = useState(null); // { secret, uri, qr }
  const [code, setCode] = useState('');
  const [busy, setBusy] = useState(false);
  const googleId = useGoogleId();
  const [password, setPassword] = useState('');
  const [removing, setRemoving] = useState(false); // removing the authenticator, waiting for Google
  useEffect(() => { platformAvailable().then(setCanPasskey); }, []);

  const run = async (fn, ok) => {
    setBusy(true);
    try { await fn(); if (ok) toast(ok); sec.reload(); } catch (e) { toast(e.name === 'NotAllowedError' ? L('Cancelled.', 'اتلغت.') : e.message, 'bad'); } finally { setBusy(false); }
  };

  const addPasskey = () => run(async () => {
    await addDevicePasskey(post, user.username);
  }, L('Done. Next time you log in with your fingerprint / face.', 'تمام. المرة الجاية هتدخل ببصمتك / وشك.'));

  const startTotp = () => run(async () => {
    const t = await post('/api/me/totp/setup');
    setTotp({ ...t, qr: await QRCode.toDataURL(t.uri, { margin: 1, width: 200 }) });
  });

  const enableTotp = () => run(async () => {
    await post('/api/me/totp/enable', { code });
    setTotp(null); setCode('');
  }, L('Authenticator linked', 'Authenticator اتربط'));

  const linkGoogle = (credential) => run(async () => {
    if (!password) throw new Error(L('Type your password first, then choose Google.', 'اكتب الباسورد الأول، وبعدين اختار جوجل.'));
    await post('/api/me/google/link', { credential, password });
    setPassword('');
  }, L('Google linked. You can log in with it from now on.', 'جوجل اتربط. تقدر تدخل بيه من دلوقتي.'));

  const disableTotp = () => {
    if (user.noPassword) { setRemoving(true); return; }
    const password = window.prompt(L('Your password', 'الباسورد بتاعك'));
    if (password) run(() => post('/api/me/totp/disable', { password }), L('Authenticator removed', 'Authenticator اتشال'));
  };

  const d = sec.data;
  return (
    <main className="page narrow">
      <TopBar title={L('Login security', 'أمان الدخول')} />
      {sec.loading && <Skeleton height={300} />}
      {sec.error && <ErrorCard error={sec.error} onRetry={sec.reload} />}
      {d && (
        <>
          <p className="small muted">{googleId ? L('Log in with Google, or add your fingerprint or an authenticator app for more safety.',
            'ادخل بجوجل، وتقدر تزود أمانك بالبصمة أو تطبيق Authenticator.')
            : L('A device you already used logs in with your password. A new device must also prove it\'s you with one of these.',
            'الجهاز اللي دخلت منه قبل كده بيدخل بالباسورد بس. أي جهاز جديد لازم يأكد إنه إنت بواحدة من دول.')}</p>

          {googleId && user.role !== 'ADMIN' && (
            <section className="card stack" data-testid="google">
              <div className="between"><h2 style={{ margin: 0 }}>Google</h2>{d.google && <span className="badge ok">{L('Linked', 'متربط')}</span>}</div>
              {d.google
                ? <p className="small muted">{L('You can log in with Google.', 'تقدر تدخل بجوجل.')}</p>
                : <>
                  <p className="small muted">{L('Type your password, then choose your Google account. After that you can log in with Google.', 'اكتب الباسورد واختار حساب جوجل بتاعك. بعدها تقدر تدخل بجوجل.')}</p>
                  <div className="field"><label htmlFor="google-pass">{L('Your password', 'الباسورد بتاعك')}</label>
                    <input id="google-pass" type="password" className="input" autoComplete="current-password" value={password} onChange={(e) => setPassword(e.target.value)} /></div>
                  {!removing && <GoogleButton clientId={googleId} onCredential={linkGoogle} />}
                </>}
            </section>
          )}

          <section className="card stack" data-testid="passkeys">
            <div className="row" style={{ gap: 8 }}><Fingerprint size={20} color="var(--copper)" /><h2 style={{ margin: 0 }}>{L('Face ID / fingerprint / Windows Hello', 'الوش / البصمة / Windows Hello')}</h2></div>
            {d.passkeys.map((p) => (
              <div key={p.id} className="between small">
                <span>{p.label} · <span className="muted">{dateTime(p.createdAt)}</span></span>
                <button type="button" className="icon-btn" aria-label={L('Remove', 'شيل')} disabled={busy} onClick={() => run(() => del(`/api/me/passkeys/${p.id}`), L('Removed', 'اتشالت'))}><Trash2 size={16} /></button>
              </div>
            ))}
            {canPasskey
              ? <button type="button" className="btn primary" disabled={busy} onClick={addPasskey}>{L('Add this device’s Face ID / fingerprint', 'ضيف بصمة الجهاز ده')}</button>
              : <p className="tiny muted">{L('This browser or device has no Face ID, fingerprint or Windows Hello.', 'المتصفح أو الجهاز ده مفيهوش بصمة ولا Face ID ولا Windows Hello.')}</p>}
          </section>

          <section className="card stack" data-testid="totp">
            <div className="row" style={{ gap: 8 }}><Smartphone size={20} color="var(--copper)" /><h2 style={{ margin: 0 }}>{L('Authenticator app', 'تطبيق Authenticator')}</h2></div>
            <p className="tiny muted">{L('After it is on, a login from a new device can ask for its 6-digit code (it changes every 30 seconds). Your phone time must be set to automatic.',
              'بعد ما يشتغل، الدخول من جهاز جديد يقدر يطلب الكود اللي فيه (6 أرقام وبيتغير كل 30 ثانية). خلي وقت الموبايل أوتوماتيك.')}</p>
            {d.totp && removing ? (
              <div className="stack">
                <p className="small muted" style={{ textAlign: 'center' }}>{L('Confirm it is you with Google to remove it:', 'أكّد إنه إنت بجوجل علشان تشيله:')}</p>
                <GoogleButton clientId={googleId} onCredential={(credential) => run(() => post('/api/me/totp/disable', { credential }), L('Authenticator removed', 'Authenticator اتشال')).then(() => setRemoving(false))} />
                <button type="button" className="btn ghost sm" onClick={() => setRemoving(false)}>{L('Cancel', 'إلغاء')}</button>
              </div>
            ) : d.totp ? (
              <div className="between small"><span className="badge ok">{L('On', 'شغال')}</span><button type="button" className="btn sm" onClick={disableTotp}>{L('Remove', 'شيله')}</button></div>
            ) : totp ? (
              <div className="stack" style={{ alignItems: 'center' }}>
                <img src={totp.qr} alt="QR" width="200" height="200" style={{ borderRadius: 12, background: '#fff', padding: 6 }} />
                <p className="tiny muted" style={{ textAlign: 'center' }}>{L('Scan with Google or Microsoft Authenticator, or type this key:', 'امسحه بـ Google أو Microsoft Authenticator، أو اكتب المفتاح ده:')}</p>
                <code dir="ltr" className="small" style={{ wordBreak: 'break-all' }}>{totp.secret}</code>
                <input className="input num" inputMode="numeric" autoComplete="one-time-code" dir="ltr" placeholder="123456" value={code} onChange={(e) => setCode(onlyDigits(e.target.value, 6))} />
                <button type="button" className="btn primary block" disabled={busy || code.length !== 6} onClick={enableTotp}>{L('Confirm', 'تأكيد')}</button>
              </div>
            ) : (
              <button type="button" className="btn" disabled={busy} onClick={startTotp}>{L('Link an authenticator app', 'اربط تطبيق Authenticator')}</button>
            )}
          </section>

          {tg.data?.enabled && (
            <section className="card stack" data-testid="telegram">
              <div className="row" style={{ gap: 8 }}><Send size={20} color="var(--copper)" /><h2 style={{ margin: 0 }}>{googleId ? L('Telegram and mobile number (optional)', 'تليجرام ورقم الموبايل (اختياري)') : 'Telegram'}</h2></div>
              <p className="small muted">{L('Get your codes and security alerts on Telegram too.', 'خلي الأكواد وتنبيهات الأمان توصلك على تليجرام كمان.')}</p>
              {googleId && !user.phone && !tg.data.phoneVerified && (
                <p className="small muted" data-testid="phone-optional">{L('Share your number in the bot to add it to your account. You only need it to withdraw at the ATM.',
                  'شارك رقمك في البوت علشان يتضاف لحسابك. هتحتاجه بس علشان تسحب من الـ ATM.')}</p>
              )}
              {!tg.data.linked && tg.data.phoneUnverified && (
                <p className="small warn" data-testid="phone-not-confirmed">{L('Your mobile number is not confirmed. Link Telegram and share your number to confirm it — until then it can\'t be used at the ATM.',
                  'رقم موبايلك مش مؤكد. اربط تليجرام وشارك رقمك علشان تأكده، ولحد ما تأكده مش هينفع تسحب بيه من الـ ATM.')}</p>
              )}
              {tg.data.linked && (tg.data.phoneVerified
                ? <p className="small good" data-testid="phone-verified">✓ {L('Your phone number is verified through Telegram.', 'رقم موبايلك اتأكد من تليجرام.')}</p>
                : <p className="small warn" data-testid="phone-unverified">{L('Last step: open the bot and tap “Share my number”.', 'آخر خطوة: افتح البوت ودوس «شارك رقمي».')}</p>)}
              {tg.data.linked
                ? <div className="between small"><span className="badge ok">{L('Linked', 'متربط')}</span><button type="button" className="btn sm" onClick={() => run(() => del('/api/me/telegram'), L('Unlinked', 'اتفك')).then(tg.reload)}>{L('Unlink', 'فك الربط')}</button></div>
                : <button type="button" className="btn" onClick={() => openTelegram().then(() => setTimeout(tg.reload, 8000)).catch((e) => toast(e.message, 'bad'))}>{L('Link Telegram', 'اربط تليجرام')}</button>}
            </section>
          )}

          <section className="card stack" data-testid="devices">
            <div className="row" style={{ gap: 8 }}><Laptop size={20} color="var(--copper)" /><h2 style={{ margin: 0 }}>{L('Remembered devices', 'الأجهزة المتذكَّرة')}</h2></div>
            {d.devices.length === 0 && <p className="small muted">{L('None yet.', 'مفيش لسه.')}</p>}
            {d.devices.map((x) => (
              <div key={x.id} className="between small">
                <span>{x.label} · <span className="muted">{L('last used', 'آخر استخدام')} {dateTime(x.lastUsedAt)}</span></span>
                <button type="button" className="icon-btn" aria-label={L('Forget', 'انساه')} disabled={busy} onClick={() => run(() => del(`/api/me/devices/${x.id}`), L('Device forgotten', 'الجهاز اتنسى'))}><Trash2 size={16} /></button>
              </div>
            ))}
          </section>
          {!d.active && googleId === '' && <p className="tiny muted row" style={{ gap: 6 }}><ShieldCheck size={14} /> {L('The new-device check turns on when e-mail sending is set up on the server.', 'فحص الجهاز الجديد بيشتغل لما إرسال الإيميل يتظبط على السيرفر.')}</p>}
        </>
      )}
    </main>
  );
}
