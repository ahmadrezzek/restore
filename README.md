# ISP Manager (phase 1)

Android app (Kotlin + Jetpack Compose) that manages MikroTik RouterOS v7 PPPoE subscribers over the REST API.

## Open and build
1. Install Android Studio (latest stable). Open this folder with File > Open.
2. Wait for Gradle sync (it downloads everything it needs).
3. Build > Build Bundle(s) / APK(s) > Build APK(s). The file is app/build/outputs/apk/debug/app-debug.apk
4. Copy it to the phone and install (allow "install unknown apps").

## Router setup (run in the RouterOS terminal)
    /certificate add name=api-cert common-name=router days-valid=3650 key-usage=digital-signature,key-encipherment,tls-server
    /certificate sign api-cert
    /ip service set www-ssl certificate=api-cert disabled=no port=8443
    /user group add name=app-api policy=read,write,api,rest-api,test,policy,sensitive
    /user add name=appuser group=app-api password=CHANGE-ME

Then in the app: Router tab > address, port 8443, user, password > Test connection > Save.

## Comment format (kept in each PPP secret)
    Name | Phone | day:15 | fee:15 | sec:2 | ap:10.10.1.5 | 2026: paid1 paid2 unpaid3

## Installation guide

[دليل تركيب الخادم وتطبيق Android](docs/installation-ar.md)
