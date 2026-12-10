// Owner panel. Plain JavaScript, no libraries, no inline handlers (CSP forbids them).
(() => {
  const $ = (sel, root = document) => root.querySelector(sel);
  const el = (tag, attrs = {}, ...kids) => {
    const n = document.createElement(tag);
    for (const [k, v] of Object.entries(attrs)) {
      if (k === 'class') n.className = v;
      else if (k === 'text') n.textContent = v;
      else n.setAttribute(k, v);
    }
    for (const kid of kids) n.append(kid);
    return n;
  };
  const say = (text, bad = false) => {
    const m = $('#msg');
    m.textContent = text;
    m.className = bad ? 'bad' : 'ok';
  };

  async function api(method, path, body) {
    const opts = { method, credentials: 'same-origin', headers: {} };
    if (body !== undefined) {
      opts.headers['Content-Type'] = 'application/json';
      opts.body = JSON.stringify(body);
    }
    const res = await fetch('/owner/api' + path, opts);
    let data = {};
    try { data = await res.json(); } catch { /* empty body */ }
    if (res.status === 401) showLogin('انتهت الجلسة، سجّل الدخول من جديد.');
    if (!res.ok) throw new Error(data.error || `خطأ ${res.status}`);
    return data;
  }

  function showLogin(note) {
    $('#app').classList.add('hidden');
    $('#login').classList.remove('hidden');
    $('#loginMsg').textContent = note || '';
  }

  function showApp(me) {
    $('#login').classList.add('hidden');
    $('#app').classList.remove('hidden');
    $('#who').textContent = `مرحباً، ${me.email}`;
    loadAccounts();
  }

  // ---- login ----------------------------------------------------------------------
  $('#loginForm').addEventListener('submit', async (e) => {
    e.preventDefault();
    const f = new FormData(e.target);
    $('#loginMsg').textContent = '';
    try {
      await api('POST', '/login', {
        email: f.get('email'), password: f.get('password'), code: f.get('code'),
      });
      e.target.reset();
      showApp(await api('GET', '/me'));
    } catch (err) {
      $('#loginMsg').textContent = err.message;
    }
  });

  $('#logout').addEventListener('click', async () => {
    try { await api('POST', '/logout'); } catch { /* already signed out */ }
    showLogin('');
  });

  // ---- tabs -----------------------------------------------------------------------
  document.querySelectorAll('nav button').forEach((b) => b.addEventListener('click', () => {
    document.querySelectorAll('nav button').forEach((x) => x.removeAttribute('aria-current'));
    b.setAttribute('aria-current', 'page');
    const tab = b.dataset.tab;
    $('#tab-accounts').classList.toggle('hidden', tab !== 'accounts');
    $('#tab-audit').classList.toggle('hidden', tab !== 'audit');
    $('#tab-routers').classList.toggle('hidden', tab !== 'routers');
    if (tab === 'audit') loadAudit();
    if (tab === 'routers') loadRouters();
    if (tab === 'accounts') loadAccounts();
  }));

  // ---- accounts -------------------------------------------------------------------
  async function loadAccounts() {
    try {
      const rows = await api('GET', '/accounts');
      const box = $('#accounts');
      box.replaceChildren();
      if (!rows.length) box.append(el('p', { class: 'muted', text: 'لا توجد حسابات بعد.' }));
      for (const a of rows) box.append(accountCard(a));
    } catch (err) {
      say(err.message, true);
    }
  }

  function accountCard(a) {
    const head = el('div', { class: 'row', style: 'justify-content:space-between' },
      el('div', {},
        el('h2', { text: `${a.network_name} — ${a.full_name}` }),
        el('div', { class: 'muted', text: `${a.email} · ${a.phone} · #${a.id}` }),
      ),
      el('div', { class: 'row' },
        disableButton(a),
      ),
    );

    const card = el('div', { class: 'card' }, head);
    if (a.disabled) card.append(el('p', { class: 'bad', text: 'الحساب معطّل' }));
    if (!a.activated_at) {
      const act = el('button', { text: 'تفعيل الحساب' });
      act.addEventListener('click', async () => {
        try {
          await api('POST', `/accounts/${a.id}/activate`);
          say('تم تفعيل الحساب');
          loadAccounts();
        } catch (err) { say(err.message, true); }
      });
      card.append(el('div', { class: 'row' }, el('p', { class: 'bad', text: 'بانتظار التفعيل: فعّله بعد التأكد من هويته' }), act));
    }

    if (!a.licences.length) {
      card.append(el('p', { class: 'muted', text: 'لا توجد تراخيص بعد.' }));
    }
    for (const l of a.licences) card.append(licenceRow(l));

    card.append(addLicenceForm(a.id));
    card.append(resetPasswordForm(a.id));
    return card;
  }

  function disableButton(a) {
    const b = el('button', { class: 'ghost', text: a.disabled ? 'تفعيل الحساب' : 'تعطيل الحساب' });
    b.addEventListener('click', async () => {
      try {
        await api('POST', `/accounts/${a.id}/disabled`, { disabled: !a.disabled });
        say(a.disabled ? 'تم تفعيل الحساب' : 'تم تعطيل الحساب');
        loadAccounts();
      } catch (err) { say(err.message, true); }
    });
    return b;
  }

  function licenceRow(l) {
    const state = l.active ? 'نشط' : 'منتهٍ أو موقوف';
    const days = el('input', { name: 'days', type: 'number', min: '1', max: '3650', value: '30', placeholder: 'أيام', style: 'flex:0 0 90px' });
    const btn = el('button', { text: 'تمديد' });
    btn.addEventListener('click', async () => {
      try {
        const r = await api('POST', `/licences/${l.id}/extend`, { days: Number(days.value) });
        say(`تم التمديد حتى ${new Date(r.expires_at).toLocaleDateString('ar')}`);
        loadAccounts();
      } catch (err) { say(err.message, true); }
    });
    return el('div', { class: 'lic row' },
      el('div', { style: 'flex:1 1 200px' },
        el('div', {}, el('span', { class: l.active ? 'ok' : 'bad', text: state })),
        el('div', { class: 'muted', text: `ينتهي: ${new Date(l.expires_at).toLocaleString('ar')}` }),
      ),
      days, btn,
    );
  }

  function addLicenceForm(accountId) {
    const days = el('input', { name: 'days', type: 'number', min: '0', max: '3650', value: '14', placeholder: 'أيام التجربة', style: 'flex:0 0 120px' });
    const btn = el('button', { type: 'button', text: 'إضافة ترخيص' });
    btn.addEventListener('click', async () => {
      try {
        await api('POST', `/accounts/${accountId}/licences`, { days: Number(days.value) });
        say('أُضيف الترخيص. يضيف العميل راوتره بالسيريال من التطبيق.');
        loadAccounts();
      } catch (err) { say(err.message, true); }
    });
    return el('div', { class: 'lic row' }, el('strong', { text: 'ترخيص حساب جديد' }), days, btn);
  }

  function resetPasswordForm(accountId) {
    const pass = el('input', { type: 'password', placeholder: 'كلمة مرور جديدة', autocomplete: 'new-password' });
    const btn = el('button', { class: 'ghost', type: 'button', text: 'إعادة تعيين كلمة المرور' });
    btn.addEventListener('click', async () => {
      try {
        const r = await api('POST', `/accounts/${accountId}/password`, { password: pass.value });
        pass.value = '';
        say(r.message);
      } catch (err) { say(err.message, true); }
    });
    return el('div', { class: 'lic row' }, pass, btn);
  }

  $('#newAccount').addEventListener('submit', async (e) => {
    e.preventDefault();
    const f = new FormData(e.target);
    try {
      await api('POST', '/accounts', {
        full_name: f.get('full_name'), email: f.get('email'), phone: f.get('phone'),
        network_name: f.get('network_name'), password: f.get('password'),
      });
      e.target.reset();
      say('تم إنشاء الحساب. أضف له ترخيصاً بسيريال الراوتر.');
      loadAccounts();
    } catch (err) { say(err.message, true); }
  });

  // ---- audit ----------------------------------------------------------------------
  async function loadAudit() {
    try {
      const rows = await api('GET', '/audit');
      const body = $('#auditRows');
      body.replaceChildren(...rows.map((r) => el('tr', {},
        el('td', { text: new Date(r.at).toLocaleString('ar') }),
        el('td', { text: r.actor }),
        el('td', { text: r.action }),
        el('td', { text: r.detail ?? '' }),
      )));
    } catch (err) { say(err.message, true); }
  }

  // ---- routers ----------------------------------------------------------------------
  function deleteRouterButton(r) {
    const btn = el('button', { class: 'ghost', text: 'حذف' });
    let armed = false;
    let resetTimer = null;
    btn.addEventListener('click', async () => {
      if (!armed) {
        armed = true;
        btn.textContent = 'اضغط للتأكيد';
        btn.classList.add('bad');
        resetTimer = setTimeout(() => { armed = false; btn.textContent = 'حذف'; btn.classList.remove('bad'); }, 4000);
        return;
      }
      clearTimeout(resetTimer);
      btn.disabled = true;
      try {
        await api('DELETE', `/routers/${r.id}`);
        say(`حُذف الراوتر ${r.serial ?? r.id}`);
        loadRouters();
      } catch (err) {
        say(err.message, true);
        btn.disabled = false;
        armed = false;
        btn.textContent = 'حذف';
        btn.classList.remove('bad');
      }
    });
    return btn;
  }

  function healthCell(r) {
    const parts = [];
    if (r.cpu != null) parts.push(`${r.cpu}%`);
    if (r.mem_free_kb != null && r.mem_total_kb > 0) {
      const usedPct = 100 - Math.round((r.mem_free_kb * 100) / r.mem_total_kb);
      parts.push(`ذاكرة ${usedPct}%`);
    }
    return parts.length ? parts.join(' · ') : '—';
  }

  async function loadRouters() {
    try {
      const rows = await api('GET', '/routers');
      const body = $('#routerRows');
      body.replaceChildren(...rows.map((r) => el('tr', {},
        el('td', {}, el('span', { class: r.online ? 'ok' : 'bad', text: r.online ? 'متصل' : 'غير متصل' })),
        el('td', {}, el('code', { text: r.serial ?? '—' })),
        el('td', {}, el('div', { text: r.network_name }), el('div', { class: 'muted', text: r.email })),
        el('td', {}, el('code', { text: r.tunnel_ip })),
        el('td', { text: r.last_seen ? new Date(r.last_seen).toLocaleString('ar') : 'لم يتصل بعد' }),
        el('td', { text: r.latency_ms != null ? `${r.latency_ms} ms` : '—' }),
        el('td', { text: healthCell(r) }),
        el('td', {}, deleteRouterButton(r)),
      )));
    } catch (err) { say(err.message, true); }
  }

  // ---- start: is there already a session? ------------------------------------------
  api('GET', '/me').then(showApp).catch(() => showLogin(''));
})();
