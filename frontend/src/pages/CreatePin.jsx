import { useState } from 'react';
import { Navigate, useLocation, useNavigate } from 'react-router-dom';
import SetPin from '../components/SetPin';
import UsernameField from '../components/UsernameField';
import { useAuth } from '../auth';
import { useL } from '../prefs';

/**
 * Right after the first login a customer chooses their own 6-digit transfer PIN. Nobody is given a PIN,
 * so there is nothing to tell them and nothing to change later. Shown once, before anything else.
 */
export default function CreatePin() {
  const L = useL();
  const { user, ready, refresh, logout } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const next = location.state?.from || '/';
  // Joining with Google gives a username made from the e-mail; the customer can choose another one first.
  const [named, setNamed] = useState(false);

  if (!ready) return null;
  if (!user) return <Navigate to="/login" replace />;
  if (!user.needsPin) return <Navigate to={user.role === 'ADMIN' ? '/admin' : next} replace />;

  if (user.noPassword && !named) {
    return (
      <div className="auth stack" data-testid="choose-username">
        <h1>{L(`Welcome, ${user.fullName.split(' ')[0]}`, `أهلًا يا ${user.fullName.split(' ')[0]}`)}</h1>
        <p className="small muted">{L('Two quick steps: your username, then your transfer PIN.', 'خطوتين سريعين: اسم المستخدم، وبعده الرقم السري للتحويل.')}</p>
        <UsernameField intro onDone={() => setNamed(true)} />
      </div>
    );
  }

  return (
    <div className="auth stack" data-testid="create-pin">
      <p className="small muted">{L('One last step: choose the PIN you will use for every transfer and to show your card. Only you know it.',
        'آخر خطوة: اختار الرقم السري اللي هتستخدمه في كل تحويل وعلشان تشوف بيانات الكارت. محدش يعرفه غيرك.')}</p>
      <SetPin page onDone={async () => { await refresh(); navigate(next, { replace: true }); }} />
      <div className="spacer" />
      <button type="button" className="btn block" onClick={logout}>{L('Log out', 'خروج')}</button>
    </div>
  );
}
