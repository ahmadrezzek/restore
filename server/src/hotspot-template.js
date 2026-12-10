import { chapScript } from './hotspot-chap.js';

const themes = {
  ocean: ['#082438', '#12344a', '#78e6ef', '#edfaff'],
  emerald: ['#092c26', '#164239', '#a2efbb', '#eefdf3'],
  sand: ['#f1e7d6', '#fff9ef', '#9b471b', '#302015'],
};

const escape = (text) => text.replace(/[&<>"'$]/g, (c) => ({
  '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;', '$': '&#36;',
})[c]);

export function buildHotspotTemplate(input) {
  if (!input || !Object.hasOwn(themes, input.theme)) return null;
  const field = (name, max) => {
    const value = input[name] ?? '';
    return typeof value === 'string' && value.length <= max ? escape(value.trim()) : null;
  };
  const name = field('name', 80);
  const phone = field('phone', 40);
  const welcome = field('welcome', 240);
  const points = field('points', 400);
  if (!name || [phone, welcome, points].includes(null)) return null;
  const [bg, card, accent, ink] = themes[input.theme];
  const header = '<h1>' + name + '</h1>' + (welcome ? '<p>' + welcome + '</p>' : '');
  const details = (phone ? '<p>الدعم: <bdi>' + phone + '</bdi></p>' : '') +
    (points ? '<h2>نقاط البيع</h2><p>' + points.replace(/\r?\n/g, '<br>') + '</p>' : '');
  const shell = (body) => '<!doctype html><html lang="ar" dir="rtl"><head><meta charset="utf-8">' +
    '<meta name="viewport" content="width=device-width,initial-scale=1"><title>' + name + '</title>' +
    '<style>body{margin:0;min-height:100vh;display:grid;place-items:center;background:' + bg +
    ';color:' + ink + ';font:16px system-ui,sans-serif}main{width:min(29rem,90vw);box-sizing:border-box;' +
    'padding:1.5rem;margin:1rem;border-radius:1rem;background:' + card +
    '}input:not([type=hidden]),button{box-sizing:border-box;width:100%;padding:.75rem;margin:.35rem 0 .7rem;border-radius:.5rem}' +
    'input{border:1px solid currentColor}button,a{color:' + accent + ';font-weight:700}button{background:' + bg +
    ';border:1px solid currentColor}p{overflow-wrap:anywhere}</style></head><body><main>' +
    header + body + details + '</main></body></html>';

  return {
    'login.html': shell('<form name="loginForm" action="$(link-login-only)" method="post" onsubmit="return hotspotDoLogin()">' +
      '<input type="hidden" name="dst" value="$(dst)"><input type="hidden" name="popup" value="true">' +
      '<input type="hidden" id="chapId" value="$(chap-id)"><input type="hidden" id="chapChallenge" value="$(chap-challenge)">' +
      '<label for="username">اسم المستخدم</label><input id="username" name="username" autocomplete="username" required>' +
      '<label for="password">كلمة المرور</label><input id="password" name="password" type="password" autocomplete="current-password" required>' +
      '<button type="submit">دخول</button><div class="error">$(error)</div></form><script>' + chapScript + '</script>'),
    'status.html': shell('<h2>حالة الاتصال</h2><p>المستخدم: $(username)</p><p>الوقت المتبقي: $(session-time-left)</p>' +
      '<p>التنزيل: $(bytes-in-nice) · الرفع: $(bytes-out-nice)</p><a href="$(link-logout)">تسجيل الخروج</a>'),
    'logout.html': shell('<h2>تم تسجيل الخروج</h2><a href="$(link-login)">تسجيل الدخول من جديد</a>'),
  };
}
