import { useState } from 'react';
import { post } from '../api';
import { useAuth } from '../auth';
import { renameBio } from '../passkey';
import { useL } from '../prefs';
import { useToast } from './Toast';

/** The customer's own username: friends send money to it. Saved as soon as "Save" is pressed. */
export default function UsernameField({ onDone, intro = false }) {
  const L = useL();
  const toast = useToast();
  const { user, refresh } = useAuth();
  const [name, setName] = useState(user?.username || '');
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const clean = name.trim().toLowerCase();

  const save = async (e) => {
    e.preventDefault();
    if (!/^[a-z0-9._]{3,30}$/.test(clean)) { setError(L('3-30 letters, numbers, dots or underscores.', 'من 3 لـ 30 حرف إنجليزي أو رقم أو نقطة أو _')); return; }
    setBusy(true); setError('');
    try {
      if (clean !== user.username) {
        await post('/api/me/username', { username: clean });
        renameBio(user.username, clean);
        await refresh();
        if (!intro) toast(L('Username changed.', 'اسم المستخدم اتغيّر.'));
      }
      onDone?.();
    } catch (err) { setError(err.message); } finally { setBusy(false); }
  };

  return (
    <form className="stack" onSubmit={save} noValidate data-testid="username-form">
      <div className="field">
        <label htmlFor="my-username">{L('Your username', 'اسم المستخدم بتاعك')}</label>
        <input id="my-username" className={`input${error ? ' invalid' : ''}`} dir="ltr" autoCapitalize="none" autoComplete="off" spellCheck={false}
          value={name} maxLength={30} onChange={(e) => { setName(e.target.value.replace(/\s/g, '')); setError(''); }} />
        {error ? <p className="error-text" role="alert">{error}</p>
          : <p className="hint">{L('Friends can send you money with it instead of your account number.', 'أصحابك يقدروا يحولولك بيه بدل رقم الحساب.')}</p>}
      </div>
      <button className="btn primary block" disabled={busy}>{intro ? L('Next', 'التالي') : L('Save', 'احفظ')}</button>
    </form>
  );
}
