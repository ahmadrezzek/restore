// Client dashboard: management of the client's own network. Plain JavaScript, no inline handlers.
(() => {
  const $ = (id) => document.getElementById(id);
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
  const when = (iso) => (iso ? new Date(iso).toLocaleString('ar') : '—');
  const td = (text, cls) => el('td', cls ? { class: cls, text: String(text ?? '—') } : { text: String(text ?? '—') });

  function health(r) {
    const parts = [];
    if (r.cpu != null) parts.push(`${r.cpu}%`);
    if (r.mem_free_kb != null && r.mem_total_kb > 0) {
      const usedPct = 100 - Math.round((r.mem_free_kb * 100) / r.mem_total_kb);
      parts.push(`ذاكرة ${usedPct}%`);
    }
    return parts.length ? parts.join(' · ') : '—';
  }

  async function load() {
    const res = await fetch('/web/api/dashboard', { credentials: 'same-origin', cache: 'no-store' });
    if (res.status === 401) { location.assign('/login'); return; }
    if (!res.ok) { $('err').textContent = 'تعذّر تحميل البيانات.'; return; }
    render(await res.json());
  }

  let managingRouter = false;

  async function routerAction(path, body, action) {
    if (managingRouter) return;
    managingRouter = true;
    $('routerStatus').textContent = 'جارٍ التنفيذ…';
    try {
      const res = await fetch('/web/api/routers' + path, {
        method: 'POST', credentials: 'same-origin', cache: 'no-store',
        headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body),
      });
      if (res.status === 401) { location.assign('/login'); return; }
      if (!res.ok) {
        $('routerStatus').textContent = ({
          400: 'تحقق من الاسم والرقم التسلسلي.',
          403: 'يلزم ترخيص فعّال على الحساب.',
          404: 'الراوتر غير موجود في هذا الحساب.',
          409: 'الرقم التسلسلي مسجّل بالفعل.',
          503: 'إعدادات WireGuard المطلوبة للتسجيل غير مكتملة على الخادم.',
        })[res.status] ?? 'تعذّر تنفيذ الطلب.';
        return;
      }
      $('routerStatus').textContent = '';
      await action(res);
    } catch {
      $('routerStatus').textContent = 'تعذّر الاتصال بالخادم.';
    } finally {
      managingRouter = false;
    }
  }

  function setupButton(router) {
    const button = el('button', { type: 'button', class: 'btn', text: 'إنشاء سكربت التسجيل' });
    button.addEventListener('click', () => routerAction('/' + router.id + '/script', {}, async (res) => {
      $('routerSetupTitle').textContent = router.name + ' · ' + router.serial;
      $('routerScript').value = await res.text();
      $('routerSetup').hidden = false;
      $('routerScript').focus();
    }));
    return button;
  }

  $('addRouter').addEventListener('submit', (event) => {
    event.preventDefault();
    routerAction('', { name: $('routerName').value.trim(), serial: $('routerSerial').value.trim() }, async () => {
      $('addRouter').reset();
      $('routerStatus').textContent = 'تمت إضافة الراوتر.';
      await load();
    });
  });

  $('closeRouterSetup').addEventListener('click', () => {
    $('routerScript').value = '';
    $('routerSetup').hidden = true;
  });

  let selectedRouter;
  let subscriberRequest;
  let visibleSubscribers = [];
  const today = new Date();
  $('paymentMonth').value = today.getFullYear() + '-' + String(today.getMonth() + 1).padStart(2, '0');

  let sectorRequest;
  function sectorButton(router) {
    const button = el('button', { type: 'button', class: 'btn', text: 'السكترات' });
    button.addEventListener('click', async () => {
      sectorRequest?.abort();
      const request = new AbortController();
      sectorRequest = request;
      $('sectorPanel').hidden = false;
      $('sectorTitle').textContent = 'سكترات ' + router.name;
      $('sectorList').replaceChildren();
      $('sectorStatus').textContent = 'جارٍ القراءة…';
      try {
        const res = await fetch('/web/api/routers/' + router.id + '/sectors', { signal: request.signal, cache: 'no-store' });
        if (res.status === 401) { location.assign('/login'); return; }
        if (!res.ok) throw new Error(res.status === 409 ? 'تحقق من تسجيل الراوتر وإعداد اتصال HTTPS في قسم المشتركين.' : 'تعذرت قراءة السكترات.');
        const { sectors } = await res.json();
        if (request.signal.aborted) return;
        $('sectorStatus').textContent = sectors.length ? '' : 'لا توجد سكترات مسجّلة.';
        for (const sector of sectors) {
          const button = el('button', { type: 'button', class: 'btn', text: 'قراءة الإعدادات عبر SSH' });
          const status = el('p', { role: 'status' });
          const editor = el('div');
          button.addEventListener('click', async () => {
            button.disabled = true;
            editor.replaceChildren();
            status.textContent = 'جارٍ الاتصال بالسكتر…';
            try {
              const query = new URLSearchParams({ host: sector.host });
              const settingsResponse = await fetch('/web/api/routers/' + router.id + '/sectors?' + query,
                { signal: request.signal, cache: 'no-store' });
              if (settingsResponse.status === 401) { location.assign('/login'); return; }
              if (settingsResponse.status === 409) {
                status.textContent = 'يلزم إعداد اتصال SSH لهذا السكتر على الخادم.';
                return;
              }
              if (!settingsResponse.ok) throw new Error();
              const { settings } = await settingsResponse.json();
              status.textContent = [
                'اسم الجهاز ' + (settings.identity || '—'),
                'SSID ' + (settings.ssid || '—'),
                'التردد ' + (settings.frequency || '—'),
                'عرض القناة ' + (settings.channelWidth || '—'),
              ].join(' · ');
              if (settings.options?.channels?.length) {
                const identity = el('input', { value: settings.identity, required: '', maxlength: '63' });
                const ssid = el('input', { value: settings.ssid, required: '', maxlength: '32' });
                const channel = el('select', { required: '' }, el('option', { value: '', text: 'اختر التردد وعرض القناة' }));
                settings.options.channels.forEach((pair, index) => {
                  channel.append(el('option', { value: String(index), text: pair.frequency + ' / ' + pair.channelWidth + ' MHz' }));
                  if (pair.frequency === settings.frequency && pair.channelWidth === settings.channelWidth) channel.value = String(index);
                });
                const save = el('button', { type: 'submit', class: 'btn', text: 'حفظ الإعدادات للإقلاع التالي' });
                const passwordField = () => el('input', { type: 'password', autocomplete: 'new-password', minlength: '8', maxlength: '64' });
                const wirelessPassword = passwordField();
                const loginPassword = passwordField();
                const form = el('form', {}, el('label', {}, 'اسم الجهاز ', identity), el('label', {}, 'SSID ', ssid),
                  settings.options.wirelessPassword ? el('label', {}, 'كلمة مرور الشبكة الجديدة ', wirelessPassword) : '',
                  settings.options.loginPassword ? el('label', {}, 'كلمة مرور الدخول الجديدة ', loginPassword) : '',
                  el('label', {}, 'التردد وعرض القناة ', channel), save);
                form.addEventListener('submit', async event => {
                  event.preventDefault();
                  if (!window.confirm('حفظ الإعدادات للبدء بها عند إعادة تشغيل السكتر؟')) return;
                  save.disabled = true;
                  try {
                    const result = await fetch('/web/api/routers/' + router.id + '/sectors?' + query, {
                      method: 'PATCH', signal: request.signal,
                      headers: { 'Content-Type': 'application/json' },
                      body: JSON.stringify({ ...settings.options.channels[channel.value], identity: identity.value, ssid: ssid.value,
                        wirelessPassword: wirelessPassword.value, loginPassword: loginPassword.value }),
                    });
                    if (result.status === 401) { location.assign('/login'); return; }
                    if (result.ok) {
                      wirelessPassword.value = '';
                      loginPassword.value = '';
                    }
                    const response = await result.json();
                    if (response.pending) {
                      status.textContent = 'توجد إعدادات معلّقة. أعد تشغيل السكتر قبل الحفظ مجددًا.';
                      return;
                    }
                    status.textContent = result.ok ? 'حُفظت الإعدادات. تُطبّق عند إعادة تشغيل السكتر.' : 'تعذّر تأكيد الحفظ. تحقق من الجهاز قبل المحاولة مجددًا.';
                  } catch {
                    if (!request.signal.aborted) status.textContent = 'تعذّر تأكيد الحفظ. تحقق من الجهاز.';
                  } finally {
                    save.disabled = false;
                  }
                });
                editor.replaceChildren(form);
              }
            } catch {
              if (!request.signal.aborted) status.textContent = 'تعذّرت قراءة الإعدادات عبر SSH.';
            } finally {
              button.disabled = false;
            }
          });
          $('sectorList').append(el('li', {}, [sector.number, sector.name, sector.host, sector.status,
            'عدد الصحون المسجّلة ' + sector.count].filter(Boolean).join(' · '), ' ', button, status, editor));
        }
      } catch (error) {
        if (!request.signal.aborted) $('sectorStatus').textContent = error.message;
      }
    });
    return button;
  }

  function subscriberButton(router) {
    const button = el('button', { type: 'button', class: 'btn', text: 'المشتركون' });
    button.addEventListener('click', () => {
      subscriberRequest?.abort();
      selectedRouter = router;
      $('subscriberConnection').reset();
      visibleSubscribers = [];
      renderSubscriberRows();
      $('subscriberTitle').textContent = 'مشتركو PPPoE · ' + router.name;
      $('subscriberStatus').textContent = '';
      $('subscriberPanel').hidden = false;
      $('loadSubscribers').focus();
    });
    return button;
  }

  async function subscriberAction(body, method = body ? 'POST' : 'GET') {
    if (!selectedRouter) return;
    subscriberRequest?.abort();
    const controller = new AbortController();
    const routerId = selectedRouter.id;
    subscriberRequest = controller;
    $('subscriberStatus').textContent = 'جارٍ الاتصال بالراوتر…';
    try {
      const req = { cache: 'no-store', signal: controller.signal };
      if (body) Object.assign(req, {
        method, headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body),
      });
      const res = await fetch('/web/api/routers/' + routerId + '/subscribers', req);
      if (controller.signal.aborted) return;
      if (res.status === 401) { location.assign('/login'); return; }
      if (!res.ok) {
        $('subscriberStatus').textContent = ({
          400: 'تحقق من بيانات الاتصال وبصمة الشهادة.',
          403: 'يلزم ترخيص فعّال.',
          409: body?.action === 'payment'
            ? 'تعذّر حفظ الدفعة لأن التعليق بلغ الحد المسموح أو يجري تعديله. حدّث القائمة قبل المحاولة.'
            : 'أكمل تسجيل الراوتر وإعداد اتصال HTTPS أولًا.',
          502: 'تعذّر الاتصال بالراوتر. تحقق من WireGuard وبيانات HTTPS وبصمة الشهادة.',
        })[res.status] ?? 'تعذّر تنفيذ الطلب.';
        return;
      }
      if (method === 'PATCH') {
        const result = await res.json();
        if (controller.signal.aborted) return;
        await subscriberAction();
        if (result.disconnected === false && selectedRouter?.id === routerId) {
          $('subscriberStatus').textContent = 'تم إيقاف الاشتراك. تعذّر تأكيد فصل الجلسة الحالية.';
        }
        return;
      }
      if (body) {
        $('apiPassword').value = '';
        $('subscriberStatus').textContent = 'تم حفظ الاتصال. اضغط تحميل المشتركين للتحقق منه.';
        return;
      }
      const { subscribers } = await res.json();
      if (controller.signal.aborted) return;
      visibleSubscribers = subscribers;
      renderSubscriberRows();
      $('subscriberStatus').textContent = 'عدد المشتركين: ' + subscribers.length;
    } catch {
      if (!controller.signal.aborted) $('subscriberStatus').textContent = 'تعذّر الاتصال بالخادم.';
    }
  }

  function renderSubscriberRows() {
    const [year, month] = $('paymentMonth').value.split('-').map(Number);
    $('subscriberRows').replaceChildren(...visibleSubscribers.map((row) => el('tr', {},
      td(row.username), td(row.name), td(row.profile),
      td(row.disabled ? 'معطّل' : row.online ? 'متصل' : 'غير متصل'),
      el('td', {}, paymentControl(row, year, month)),
      el('td', {}, subscriberStatusButton(row)),
    )));
  }

  function paymentControl(row, year, month) {
    if (!Number.isInteger(year) || !Number.isInteger(month)) return 'اختر شهرًا';
    const paid = row.payments.find((entry) => entry.year === year && entry.month === month)?.paid;
    const select = el('select', { 'aria-label': 'دفعة ' + row.username },
      el('option', { value: '', text: 'اختر الحالة' }),
      el('option', { value: 'paid', text: 'مدفوع' }),
      el('option', { value: 'unpaid', text: 'غير مدفوع' }));
    select.value = paid === undefined ? '' : paid ? 'paid' : 'unpaid';
    select.addEventListener('change', async () => {
      if (!select.value) {
        renderSubscriberRows();
        return;
      }
      select.disabled = true;
      await subscriberAction({ action: 'payment', username: row.username, year, month, paid: select.value === 'paid' }, 'PATCH');
      if (select.isConnected) renderSubscriberRows();
    });
    return select;
  }

  $('paymentMonth').addEventListener('change', renderSubscriberRows);

  function subscriberStatusButton(row) {
    const label = row.disabled ? 'تفعيل الاشتراك' : 'إيقاف الاشتراك';
    const button = el('button', { type: 'button', class: 'btn', text: label });
    button.addEventListener('click', async () => {
      if (!window.confirm(label + ' للمشترك ' + row.username + '؟')) return;
      $('subscriberRows').querySelectorAll('button').forEach((item) => { item.disabled = true; });
      await subscriberAction({ username: row.username, disabled: !row.disabled }, 'PATCH');
      $('subscriberRows').querySelectorAll('button').forEach((item) => { item.disabled = false; });
    });
    return button;
  }

  $('loadSubscribers').addEventListener('click', () => subscriberAction());
  $('subscriberConnection').addEventListener('submit', (event) => {
    event.preventDefault();
    subscriberAction({
      username: $('apiUser').value, password: $('apiPassword').value,
      port: Number($('apiPort').value), fingerprint: $('apiFingerprint').value,
    });
    $('apiPassword').value = '';
  });

  let hotspotRouter;
  let hotspotBusy = false;

  function hotspotButton(router) {
    const button = el('button', { type: 'button', class: 'btn', text: 'الهوتسبوت' });
    button.addEventListener('click', () => {
      if (hotspotBusy) return;
      hotspotRouter = router;
      $('hotspotTitle').textContent = 'صفحات الهوتسبوت · ' + router.name;
      $('hotspotPanel').hidden = false;
      $('hotspotPublish').reset();
      $('hotspotRestore').reset();
      $('hotspotResult').textContent = '';
      renderHotspotDesign();
      $('hotspotName').focus();
    });
    return button;
  }

  async function hotspotAction(router, body) {
    if (!router || hotspotBusy) return;
    const action = body.action === 'restore' ? 'استعادة النسخة'
      : body.action === 'design' ? 'نشر القالب' : 'نشر الصفحات';
    if (!window.confirm(action + ' على الراوتر ' + router.name + '؟')) return;
    hotspotBusy = true;
    $('hotspotResult').textContent = 'جارٍ الاتصال بالراوتر…';
    try {
      const res = await fetch('/web/api/routers/' + router.id + '/hotspot', {
        method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body),
      });
      if (res.status === 401) { location.assign('/login'); return; }
      const result = await res.json();
      const status = res.ok ? 'تم تنفيذ العملية.' : ({
        400: 'تحقق من ملفات الصفحات أو معرّف النسخة.',
        403: 'يلزم ترخيص فعّال.',
        404: 'الراوتر أو النسخة الاحتياطية غير موجود.',
        409: 'تحقق من اتصال HTTPS ومجلد الهوتسبوت النشط، أو انتظر انتهاء العملية الجارية.',
        502: result.page ? 'تعذّر التحقق من نشر الملف ' + result.page + '.' : 'تعذّر التحقق من ملفات الراوتر أو النسخة الاحتياطية.',
      })[res.status] ?? 'تعذّر تنفيذ العملية.';
      $('hotspotResult').textContent = status + (result.backupId ? ' معرّف النسخة: ' + result.backupId : '');
    } catch {
      $('hotspotResult').textContent = 'تعذّر الاتصال بالخادم.';
    } finally {
      hotspotBusy = false;
    }
  }

  function hotspotDesign() {
    return {
      theme: $('hotspotTheme').value, name: $('hotspotName').value,
      phone: $('hotspotPhone').value, welcome: $('hotspotWelcome').value,
      points: $('hotspotPoints').value,
    };
  }

  function renderHotspotDesign() {
    const template = hotspotDesign();
    $('hotspotDesignPreview').className = 'hotspot-preview ' + template.theme;
    $('hotspotPreviewName').textContent = template.name || 'اسم الشبكة';
    $('hotspotPreviewWelcome').textContent = template.welcome;
    $('hotspotPreviewPhone').textContent = template.phone ? 'الدعم: ' + template.phone : '';
    $('hotspotPreviewPoints').textContent = template.points;
  }

  $('hotspotDesign').addEventListener('input', renderHotspotDesign);
  $('hotspotDesign').addEventListener('submit', (event) => {
    event.preventDefault();
    hotspotAction(hotspotRouter, { action: 'design', template: hotspotDesign() });
  });

  $('hotspotPublish').addEventListener('submit', async (event) => {
    event.preventDefault();
    const router = hotspotRouter;
    const fields = { 'login.html': 'hotspotLogin', 'status.html': 'hotspotStatusPage', 'logout.html': 'hotspotLogout' };
    const pages = {};
    try {
      for (const [name, field] of Object.entries(fields)) {
        const file = $(field).files[0];
        if (!file || file.size > 48 * 1024) {
          $('hotspotResult').textContent = 'اختر الملفات الثلاثة بحجم لا يتجاوز 48 كيلوبايت لكل ملف.';
          return;
        }
        pages[name] = await file.text();
      }
      if (hotspotRouter === router) await hotspotAction(router, { action: 'publish', pages });
    } catch {
      $('hotspotResult').textContent = 'تعذّرت قراءة ملف الصفحات.';
    }
  });

  $('hotspotRestore').addEventListener('submit', (event) => {
    event.preventDefault();
    hotspotAction(hotspotRouter, { action: 'restore', backupId: $('hotspotBackup').value.trim() });
  });

  function render(d) {
    const onlineRouters = d.routers.filter(router => router.online).length;
    const summaries = [
      ['الراوترات المتصلة', onlineRouters + ' / ' + d.routers.length, 'ok'],
      ['الراوترات غير المتصلة', d.routers.length - onlineRouters, onlineRouters < d.routers.length ? 'warn' : ''],
      ['التراخيص النشطة', d.licences.filter(licence => licence.active).length, ''],
    ];
    $('networkSummary').replaceChildren(...summaries.map(([label, value, color]) =>
      el('section', { class: 'network-stat card' },
        el('span', { class: 'muted', text: label }),
        el('strong', { class: color, dir: 'ltr', text: String(value) }),
      )
    ));
    $('title').textContent = `شبكة ${d.account.network_name}`;
    if (!$('hotspotName').value) $('hotspotName').value = d.account.network_name ?? '';

    const live = $('live');
    live.classList.remove('hidden');
    live.replaceChildren(
      el('h2', { text: d.live ? 'الراوتر متصل' : 'الراوتر غير متصل بالخادم حالياً' }),
      el('p', { class: d.live ? 'ok' : 'muted', text: d.live
        ? 'البيانات الحية متاحة الآن.'
        : 'تظهر البيانات الحية عند اتصال الراوتر. ما يُعرض أدناه آخر ما وصل إلى الخادم.' }),
    );

    $('account').replaceChildren(
      el('p', { text: d.account.full_name }),
      el('p', { class: 'muted', text: d.account.email }),
      el('p', { class: 'muted', text: d.account.phone }),
    );

    $('licences').replaceChildren(...(d.licences.length
      ? d.licences.map((l) => el('p', {},
          el('span', { class: l.active ? 'ok' : 'bad', text: l.active ? 'نشط' : 'منتهٍ' }),
          el('div', { class: 'muted', text: `ينتهي: ${when(l.expires_at)}` }),
        ))
      : [el('p', { class: 'muted', text: 'لا توجد تراخيص.' })]));

    $('routers').replaceChildren(...d.routers.map((r) => el('tr', {},
      el('td', {}, el('span', { class: r.online ? 'ok' : 'bad', text: r.online ? 'متصل' : 'غير متصل' })),
      td(r.name),
      el('td', {}, el('code', { text: r.serial ?? '—' })),
      td(when(r.last_seen)),
      td(r.latency_ms != null ? `${r.latency_ms} ms` : '—'),
      td(health(r)),
      el('td', {}, setupButton(r), ' ', sectorButton(r), ' ', subscriberButton(r), ' ', hotspotButton(r)),
    )));

    $('activity').replaceChildren(...d.activity.map((a) => el('tr', {},
      td(when(a.at)), td(a.action), td(a.detail),
    )));

    $('appLink').replaceChildren(d.app_url
      ? el('a', { class: 'btn', href: d.app_url, rel: 'noopener', text: 'تحميل تطبيق ARAM-TEK' })
      : el('p', { class: 'muted', text: 'رابط التحميل قريباً.' }));
  }

  $('logout').addEventListener('click', async () => {
    try { await fetch('/web/api/logout', { method: 'POST', credentials: 'same-origin' }); } catch { /* ignore */ }
    location.assign('/login');
  });

  load().catch(() => { $('err').textContent = 'تعذّر الاتصال بالخادم.'; });
})();
