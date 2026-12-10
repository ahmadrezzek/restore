// Sign-up: creates a pending account, then offers a WhatsApp message asking the owner to activate it.
(() => {
  const form = document.getElementById('form');
  const msg = document.getElementById('msg');
  const done = document.getElementById('doneCard');
  const waNumber = done.dataset.wa || '';

  form.addEventListener('submit', async (e) => {
    e.preventDefault();
    msg.textContent = '';
    const f = new FormData(form);
    const btn = form.querySelector('button[type=submit]');
    btn.disabled = true;
    const data = Object.fromEntries(f.entries());
    try {
      const res = await fetch('/auth/signup', {
        method: 'POST',
        credentials: 'same-origin',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(data),
      });
      const out = await res.json().catch(() => ({}));
      if (!res.ok) throw new Error(out.error || 'تعذّر إنشاء الحساب.');

      const text = [
        'طلب تفعيل حساب ARAM-TEK',
        `الاسم: ${data.full_name}`,
        `البريد: ${data.email}`,
        `الجوال: ${data.phone}`,
        `الشبكة: ${data.network_name}`,
      ].join('\n');
      const link = waNumber
        ? `https://wa.me/${waNumber}?text=${encodeURIComponent(text)}`
        : '#';
      document.getElementById('waLink').href = link;
      if (!waNumber) document.getElementById('waLink').textContent = 'تواصل معنا لتفعيل حسابك';
      form.parentElement.classList.add('hidden');
      done.classList.remove('hidden');
    } catch (err) {
      msg.textContent = err.message;
      btn.disabled = false;
    }
  });
})();
