import { Outlet } from 'react-router-dom';
import { useL } from '../prefs';

export const QAF = 'M340 240Q280 240 230 218Q179 195 142 154Q106 114 86 61Q65 8 65 -53Q65 -108 80 -166Q95 -225 120 -269H268Q252 -215 243 -156Q234 -96 234 -50Q234 23 274 64Q315 106 394 106H552Q651 106 696 82Q740 58 740 4V0H679Q598 0 538 -34Q477 -67 443 -124Q409 -182 409 -254Q409 -336 449 -390Q489 -445 560 -472Q632 -499 726 -499H909V-37Q909 104 839 172Q769 240 613 240ZM740 -134V-365H718Q672 -365 641 -352Q610 -338 596 -312Q581 -286 581 -246Q581 -210 598 -184Q616 -159 647 -146Q678 -134 717 -134Z';

/** Login, sign-up and the first steps. On a laptop the brand fills the other half of the screen. */
export default function AuthFrame() {
  const L = useL();
  return (
    <div className="auth-frame">
      <div className="auth-side"><Outlet /></div>
      <aside className="auth-brand" aria-hidden="true">
        <svg viewBox="40 -810 900 1075">
          <path d={QAF} fill="#F4F7F6" />
          {[549, 739].map((x) => (
            <g key={x}>
              <circle cx={x} cy="-700" r="90" fill="#3AA6E0" /><circle cx={x} cy="-700" r="76" fill="#8FD3FF" />
              <text x={x} y="-688" textAnchor="middle" fontSize="50" fontWeight="800" fill="#0E3A5C" fontFamily="'Noto Kufi Arabic', sans-serif">قرش</text>
            </g>
          ))}
        </svg>
        <p>{L('Your money has a conscience', 'صوت ضميرك في فلوسك')}</p>
      </aside>
    </div>
  );
}
