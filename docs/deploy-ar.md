# رفع وتنصيب ISP Manager

## رفع الكود إلى GitHub

فك الضغط بجانب نسخة جديدة من المستودع. نفّذ من المجلد الذي يحتوي ملف ZIP، في Git Bash أو Linux:

```bash
unzip isp-source.zip -d isp-package
git clone https://github.com/ahmadrezzek/isp.git isp-github
cd isp-github
git switch -c release/isp-manager
cp -a ../isp-package/isp/. .
git add -A
git diff --cached --stat
git commit -m "Prepare ISP Manager for deployment"
git push -u origin release/isp-manager
```

سجّل دخولك إلى GitHub بحساب يملك صلاحية الكتابة. افتح Pull Request من الفرع الجديد إلى الفرع الرئيسي وراجع التغييرات قبل الدمج. احتفظ بملف ZIP ومفاتيح الخادم وقاعدة البيانات خارج المستودع.

## التنصيب على خادم Linux جديد

يتطلب المثال systemd وصلاحية sudo وNode.js حديثًا مثبتًا في `/usr/bin/node`، بإصدار 22.13 أو أحدث. ثبّت كذلك unzip وOpenSSL وCaddy. يمكنك استخدام الأرشيف مباشرة قبل رفعه إلى GitHub.

من اللابتوب، استبدل عنوان الخادم واسم المستخدم ثم نفّذ:

```bash
scp isp-source.zip admin@SERVER_IP:~/
ssh admin@SERVER_IP
```

على الخادم الجديد:

```bash
/usr/bin/node --version
unzip -t ~/isp-source.zip
getent passwd isp >/dev/null || sudo useradd --system --user-group --no-create-home isp
sudo unzip ~/isp-source.zip -d /opt
sudo install -d -o isp -g isp -m 0700 /opt/isp/data
sudo install -d -m 0750 /etc/isp
sudo install -m 0600 /dev/null /etc/isp/server.env
sudo sh -c 'printf "MASTER_KEY=%s\nADMIN_KEY=%s\n" "$(openssl rand -hex 32)" "$(openssl rand -hex 32)" >> /etc/isp/server.env'
sudoedit /etc/isp/server.env
```

أضف السطور التالية إلى الملف واضبط نطاقك:

```ini
PUBLIC_URL=https://isp.example.com
PORT=8080
HOST=127.0.0.1
```

إذا كنت تحدّث خادمًا موجودًا، خذ نسخة احتياطية وتجاوز أوامر إنشاء ملف البيئة والمفاتيح. احتفظ بقاعدة البيانات ومفتاح توقيع الترخيص وقيمة `MASTER_KEY` الحالية.

```bash
sudo install -m 0644 /opt/isp/deploy/isp-server.service /etc/systemd/system/isp-server.service
sudo systemctl daemon-reload
sudo systemctl enable --now isp-server
curl -fsS http://127.0.0.1:8080/health
```

وجّه DNS للنطاق إلى الخادم وافتح TCP 80 و443 لـ Caddy. أضف إعداد النطاق إلى Caddyfile الموجود أو استخدم التالي في خادم جديد:

```caddyfile
isp.example.com {
    reverse_proxy 127.0.0.1:8080
}
```

```bash
sudo caddy validate --config /etc/caddy/Caddyfile
sudo systemctl enable --now caddy
sudo systemctl reload caddy
curl -fsS https://isp.example.com/health
```

## حساب المالك

نفّذ من Bash على الخادم. استبدل البريد واستخدم كلمة مرور قوية. احفظ مفتاح TOTP الذي يطبعه الأمر في تطبيق المصادقة.

```bash
cd /opt/isp/server
read -rsp 'Owner password: ' ISP_OWNER_PASSWORD
printf '\n'
printf '%s\n' "$ISP_OWNER_PASSWORD" | sudo sh -c '
  set -a
  . /etc/isp/server.env
  set +a
  IFS= read -r OWNER_PASSWORD
  export OWNER_PASSWORD
  export NODE_ENV=production DB_PATH=/opt/isp/data/server.db LICENCE_KEY_PATH=/opt/isp/data/licence-signing.pem
  exec runuser -u isp -m -- /usr/bin/node src/owner.js create "$1"
' sh owner@example.com
unset ISP_OWNER_PASSWORD
```

أنشئ حساب العميل من موقعك، ثم فعّله وأصدر له ترخيصًا من لوحة المالك. لإعداد WireGuard وتسجيل الراوترات وتشغيل SSH للسكترات، افتح `docs/installation-ar.md` داخل الحزمة. لبناء Android على نطاقك غيّر `SERVER_URL` في `app/build.gradle.kts` ثم ابنِ APK وفق الدليل. شفرة Android الحالية تشير إلى `https://aramtek.tech`.

لرؤية سجلات الخدمة استخدم `sudo journalctl -u isp-server -n 50 --no-pager`.
