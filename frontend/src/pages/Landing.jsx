import { useEffect, useMemo, useRef, useState } from 'react';
import { Link, Navigate, useNavigate } from 'react-router-dom';
import { useAuth } from '../auth';
import { QAF } from '../components/AuthFrame';
import { GoogleButton, useGoogleId } from '../google';
import { usePrefs, useL } from '../prefs';
import './landing.css';

/*
 * What a new visitor sees first. "قرشين" means two piasters, and in the logo they are the two dots of the letter ق.
 * Here the two coins leave the letter, do a job on every screen as you scroll, and come back to it at sign-up.
 */

const Spot = ({ i, className = '' }) => <i className={`l-spot ${className}`} data-coin={i} aria-hidden="true" />;

function Letter({ className = '' }) {
  return (
    <div className={`l-letter ${className}`}>
      <svg viewBox="40 -810 900 1075" aria-hidden="true"><path d={QAF} fill="currentColor" /></svg>
      <Spot i={0} className="dot-a" /><Spot i={1} className="dot-b" />
    </div>
  );
}

function Coin({ innerRef }) {
  return (
    <div className="l-coin" ref={innerRef}>
      <div className="l-coin-body">
        {Array.from({ length: 9 }, (_, k) => <span key={k} className="edge" style={{ transform: `translateZ(${k - 4}px)` }} />)}
        <span className="face">قرش</span><span className="face back">قرش</span>
      </div>
    </div>
  );
}

/** The fine line pattern of banknotes, drawn once. */
function Rosette() {
  const paths = useMemo(() => Array.from({ length: 9 }, (_, k) => {
    let d = '';
    for (let a = 0; a <= 360; a += 1.5) {
      const t = (a * Math.PI) / 180;
      const r = 300 + 62 * Math.sin(12 * t + (k * Math.PI) / 4.5) + 34 * Math.sin(5 * t - k * 0.35);
      d += `${a ? 'L' : 'M'}${(500 + r * Math.cos(t)).toFixed(1)} ${(500 + r * Math.sin(t)).toFixed(1)}`;
    }
    return `${d}Z`;
  }), []);
  return <svg className="l-rosette" viewBox="0 0 1000 1000" aria-hidden="true">{paths.map((d) => <path key={d.slice(0, 24)} d={d} />)}</svg>;
}

/** Moves the two coins between their places on the page. Between two screens they fly; on a screen they stay put. */
function useCoins(root, coins) {
  const live = useRef(() => {});
  useEffect(() => {
    const el = root.current;
    if (!el) return undefined;
    const still = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    let stops = [];
    let frame = 0;
    let until = 0;
    const measure = () => {
      const top = el.getBoundingClientRect().top;
      const left = el.getBoundingClientRect().left;
      stops = [...el.querySelectorAll('[data-stop]')].map((s) => {
        const b = s.getBoundingClientRect();
        return {
          mid: b.top - top + b.height / 2,
          spots: [0, 1].map((i) => {
            const r = s.querySelector(`[data-coin="${i}"]`).getBoundingClientRect();
            return { x: r.left - left + r.width / 2, y: r.top - top + r.height / 2, size: r.width };
          }),
        };
      });
    };
    const place = () => {
      frame = 0;
      const now = performance.now();
      if (now < until) { measure(); frame = requestAnimationFrame(place); }
      if (!stops.length) return;
      const here = window.innerHeight / 2 - el.getBoundingClientRect().top;
      let n = 0;
      while (n < stops.length - 2 && here > stops[n + 1].mid) n += 1;
      const a = stops[n];
      const b = stops[n + 1];
      const raw = Math.min(1, Math.max(0, (here - a.mid) / (b.mid - a.mid)));
      coins.current.forEach((c, i) => {
        // The second coin leaves a moment after the first.
        let t = Math.min(1, Math.max(0, (raw - 0.2 - i * 0.07) / 0.53));
        t = still ? Math.round(raw) : t * t * (3 - 2 * t);
        const p = a.spots[i];
        const q = b.spots[i];
        const size = p.size + (q.size - p.size) * t;
        const swing = still ? 0 : Math.sin(t * Math.PI) * Math.min(90, window.innerWidth * 0.08) * (i ? 1 : -1);
        c.style.transform = `translate3d(${p.x + (q.x - p.x) * t + swing}px, ${p.y + (q.y - p.y) * t}px, 0) scale(${size / 100})`;
        c.firstChild.style.transform = `rotateZ(${still ? 0 : (i ? 1 : -1) * 360 * t}deg) rotateY(${still ? 0 : 720 * t}deg)`;
      });
      el.style.setProperty('--turn', still ? '0deg' : `${here / 14}deg`);
    };
    const ask = () => { if (!frame) frame = requestAnimationFrame(place); };
    const again = () => { measure(); ask(); };
    live.current = (ms) => { until = performance.now() + ms; ask(); };
    again();
    const size = new ResizeObserver(again);
    size.observe(el);
    el.querySelectorAll('.l-words, .l-talk').forEach((x) => size.observe(x)); // e.g. Google's button arriving
    window.addEventListener('scroll', ask, { passive: true });
    window.addEventListener('resize', again);
    document.fonts?.ready.then(again);

    // Things that happen once, when their screen arrives.
    const seen = new IntersectionObserver((list) => list.forEach((e) => { if (e.isIntersecting) { e.target.classList.add('in'); seen.unobserve(e.target); } }), { threshold: 0.35 });
    el.querySelectorAll('[data-stop]').forEach((s) => seen.observe(s));
    return () => { cancelAnimationFrame(frame); size.disconnect(); seen.disconnect(); window.removeEventListener('scroll', ask); window.removeEventListener('resize', again); };
  }, [root, coins]);
  return live;
}

const money = (n) => Math.round(n).toLocaleString('en-US');
const FREE = 4500;
const DAYS = 17;

function Decide({ live }) {
  const L = useL();
  const [price, setPrice] = useState(1500);
  const r = price / FREE;
  const verdict = r <= 0.2 ? 'yes' : r <= 1 ? 'if' : 'no';
  const words = {
    yes: [L('It fits', 'مناسب'), L(`You still have EGP ${money(FREE - price)} until payday.`, `هيفضل معاك ${money(FREE - price)} جنيه لحد القبض.`)],
    if: [L('It fits, if', 'مناسب بشرط'), L(`Keep to EGP ${money((FREE - price) / DAYS)} a day until payday.`, `لو مشيت على ${money((FREE - price) / DAYS)} جنيه في اليوم لحد القبض.`)],
    no: [L('Not now', 'مش دلوقتي'), L(`You are EGP ${money(price - FREE)} short. Make it a goal and save for it.`, `ناقصك ${money(price - FREE)} جنيه. خليه هدف ونحوّشله سوا.`)],
  }[verdict];
  return (
    <section className="l-screen l-decide" data-stop>
      <div className="l-words">
        <h2>{L('Can I afford this?', 'أقدر أصرف ده؟')}</h2>
        <p>{L('Ask before you buy. The answer comes from your own numbers: what is left, the bills on the way, and the days to payday.',
          'اسأله قبل ما تشتري. الرد بيطلع من أرقامك إنت: الفاضل، والفواتير اللي جاية، والأيام الباقية على القبض.')}</p>
        <label className="l-price">
          <span>{L('Move the price of the jacket', 'حرّك سعر الجاكيت')}</span>
          <input type="range" min="100" max="6000" step="50" value={price} dir="ltr"
            onChange={(e) => { setPrice(Number(e.target.value)); live.current(500); }} />
        </label>
        <div className={`l-verdict ${verdict}`} aria-live="polite"><b>{words[0]}</b><span>{words[1]}</span></div>
        <small>{L(`Example: EGP ${money(FREE)} left and ${DAYS} days to payday.`, `مثال: فاضل ${money(FREE)} جنيه و${DAYS} يوم على القبض.`)}</small>
      </div>
      <div className="l-scale" style={{ '--tilt': `${Math.max(-13, Math.min(13, (r - 0.6) * 20))}deg` }} aria-hidden="true">
        <div className="beam">
          <div className="pan left"><div className="dish"><span className="tag">{money(price)}</span></div></div>
          <div className="pan right"><div className="dish"><Spot i={0} /><Spot i={1} /></div></div>
        </div>
        <div className="post" />
      </div>
    </section>
  );
}

export default function Landing() {
  const L = useL();
  const { lang, update } = usePrefs();
  const { user, ready, google } = useAuth();
  const navigate = useNavigate();
  const clientId = useGoogleId();
  const root = useRef(null);
  const coins = useRef([]);
  const live = useCoins(root, coins);
  const join = useRef(null);
  const [error, setError] = useState('');

  if (ready && user) return <Navigate to={user.role === 'ADMIN' ? '/admin' : '/'} replace />;

  const viaGoogle = async (credential) => {
    setError('');
    try {
      const u = await google(credential);
      if (u?.step) { navigate('/login', { state: { step: u.step } }); return; }
      navigate(u.needsPin ? '/profile?open=1' : '/');
    } catch (e) { setError(e.message); }
  };
  const toJoin = () => join.current.scrollIntoView({ behavior: window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth' });
  const months = L(['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug'], ['يناير', 'فبراير', 'مارس', 'أبريل', 'مايو', 'يونيو', 'يوليو', 'أغسطس']);

  return (
    <main className="l-root" ref={root} data-testid="landing">
      <div className="l-coins" aria-hidden="true">
        {[0, 1].map((i) => <Coin key={i} innerRef={(c) => { if (c) coins.current[i] = c; }} />)}
      </div>

      <section className="l-screen l-hero" data-stop>
        <header>
          <img src="/ershein-logo-dark.png" alt="قِرشين Ershein" />
          <nav>
            <button type="button" onClick={() => update({ lang: lang === 'ar' ? 'en' : 'ar' })}>{L('عربي', 'English')}</button>
            <Link to="/login">{L('Log in', 'دخول')}</Link>
          </nav>
        </header>
        <Rosette />
        <Letter />
        <div className="l-words">
          <h1>{L('Your money has a conscience', 'صوت ضميرك في فلوسك')}</h1>
          <p>{L('Ershein keeps count with you: where it went, what is left, and whether you can spend it.',
            'قرشين بيعدّ معاك: راحت فين، وفاضل كام، وينفع تصرف ولا لأ.')}</p>
          <div className="l-go">
            <button type="button" className="l-btn" onClick={toJoin}>{L('Open your account', 'اعمل حسابك')}</button>
            <Link to="/login" className="l-link">{L('I have an account', 'عندي حساب')}</Link>
          </div>
        </div>
      </section>

      <section className="l-screen l-say" data-stop>
        <div className="l-words">
          <h2>{L('Say it, and it is written down', 'قولها، وقرشين يسجّلها')}</h2>
          <p>{L('By voice, by hand, from a photo of the receipt, or from your bank’s message.', 'بصوتك، أو بإيدك، أو من صورة الفاتورة، أو من رسالة البنك.')}</p>
        </div>
        <div className="l-talk">
          <blockquote>{L('I spent 200 on fuel and 50 on bread for the house', 'صرفت 200 بنزين و50 عيش للبيت')}</blockquote>
          <div className="wave" aria-hidden="true">{Array.from({ length: 36 }, (_, k) => <i key={k} style={{ height: `${18 + Math.abs(Math.sin(k * 0.9) * Math.cos(k * 0.31)) * 82}%`, animationDelay: `${k * 28}ms` }} />)}</div>
          <ul>
            <li><Spot i={0} /><b>{L('Fuel', 'بنزين')}</b><span>{L('Transport, personal', 'مواصلات، شخصي')}</span><strong>200</strong></li>
            <li><Spot i={1} /><b>{L('Bread', 'عيش')}</b><span>{L('Groceries, for the house', 'أكل وبقالة، للبيت')}</span><strong>50</strong></li>
          </ul>
        </div>
      </section>

      <Decide live={live} />

      <section className="l-screen l-save" data-stop>
        <div className="l-words">
          <h2>{L('A piaster on a piaster', 'حط القرش عالقرش')}</h2>
          <p>{L('Tell it what you are saving for. It gives you a plan: what to cut, how much a month, and the date you get there. No loans and no interest.',
            'قوله بتحوّش لإيه، يعملك خطة: تقلل في إيه، وكام في الشهر، وهتوصل إمتى. من غير قروض ولا فوايد.')}</p>
        </div>
        <div className="l-stacks" aria-hidden="true">
          {months.map((m, k) => (
            <div key={m} className="col">
              {k >= 6 && <Spot i={k - 6} />}
              {Array.from({ length: k + 2 }, (_, d) => <i key={d} style={{ transitionDelay: `${k * 70 + d * 45}ms` }} />)}
              <span>{m}</span>
            </div>
          ))}
        </div>
      </section>

      <section className="l-screen l-circle" data-stop>
        <div className="l-ring" aria-hidden="true">
          {months.map((m, k) => <span key={m} className={k === 0 ? 'you' : ''} style={{ '--k': k }}>{k === 0 ? L('Your turn', 'دورك') : m}</span>)}
          <div className="pot"><Spot i={0} /><Spot i={1} /></div>
        </div>
        <div className="l-words">
          <h2>{L('It knows how we live', 'فاهم عيشتنا')}</h2>
          <p>{L('The gam’eya and whose turn it is. Who owes whom. Splitting the bill. The house, its budget and one shopping list. Ramadan, school season and zakat.',
            'الجمعية ودور مين. مين عليه لمين. تقسيم الفاتورة. البيت وميزانيته وقايمة مشتريات واحدة. رمضان والمدارس والزكاة.')}</p>
        </div>
      </section>

      <section className="l-screen l-join" data-stop ref={join}>
        <Letter />
        <div className="l-words">
          <h2>{L('Start with two piasters', 'ابدأ بقرشين')}</h2>
          <p>{L('One tap with Google. No password, no codes, no phone number.', 'ضغطة واحدة بجوجل. من غير باسورد ولا أكواد ولا رقم موبايل.')}</p>
          {error && <p className="l-error" role="alert">{error}</p>}
          {clientId ? <GoogleButton clientId={clientId} onCredential={viaGoogle} />
            : clientId === '' && <Link to="/register" className="l-btn">{L('Open your account', 'اعمل حسابك')}</Link>}
          <Link to="/login" className="l-link">{L('I have an account', 'عندي حساب')}</Link>
        </div>
        <footer>{L('A training project by team Status 404 in the Digital Egypt Pioneers Initiative. The bank balances in it are simulated, not real money.',
          'مشروع تدريبي لفريق Status 404 في مبادرة رواد مصر الرقمية. أرصدة البنك اللي جواه تجريبية، مش فلوس حقيقية.')}</footer>
      </section>
    </main>
  );
}
