# AGENTS.md — памятка для разработчиков и AI-агентов

Репозиторий: `Re-Date/soulshalevibed` — исходники Soulshale (Rust, Minecraft-сервер) и Android-приложения `dev.soulshale.controller` (Kotlin + Jetpack Compose, Material You).

Перед изменениями прочитайте `ABOUT.md` — там описаны архитектура, пути хранения данных и ограничения Android-порта.

## Структура

- `crates/` — Rust-workspace Soulshale. Основное для Android:
  - `crates/soulshale/src/main.rs` — запуск сервера, `android_defaults()`, `control_socket()`, отключение плагинов/sleep на Android.
  - `crates/soulshale/src/settings.rs` — CLI `settings get|set <json> --dir <path>`.
  - `crates/soulshale-plugin-bridge/` — интеграция OpenBukkit/Java (на Android не используется).
- `android/` — Gradle-проект приложения:
  - `app/src/main/java/dev/soulshale/controller/ServerEngine.kt` — запуск `libsoulshale.so`, control socket, состояние, логи, команды, CLI настроек, файловый API.
  - `app/src/main/java/dev/soulshale/controller/ServerService.kt` — foreground-сервис, уведомление, wake/Wi-Fi locks, обработка `ACTION_START`/`ACTION_STOP`.
  - `app/src/main/java/dev/soulshale/controller/MainActivity.kt` — навигация по вкладкам, EULA, запрос разрешения на уведомления.
  - `DashboardScreen.kt`, `ConsoleScreen.kt`, `PlayersScreen.kt`, `WorldScreen.kt`, `LogsScreen.kt`, `SettingsScreen.kt`, `FileBrowserScreen.kt` — экраны.
  - `Theme.kt`, `AppPrefs.kt`, `Common.kt` — Material You-тема/палитры, SharedPreferences, общие компоненты.
  - `app/src/main/jniLibs/arm64-v8a/libsoulshale.so` — отслеживаемый в git бинарник ядра (см. ниже).
- `docs/` — документация upstream: `control-socket.md`, `configuration.md`, `plugins.md`.
- `NOTICE`, `LICENSE` — лицензия Apache-2.0 и уведомления.

## Правила безопасности и совместимости

- **Не включайте на Android** плагины/OpenBukkit, автообновление, sleep-режим и нативные `.so`-плагины: сервер должен работать без Java. В `main.rs` для `target_os = "android"` уже стоят нужные дефолты и принудительные ограничения.
- **Не меняйте значение `online-mode` по умолчанию** (оно `true`): это защита от входа с пиратских клиентов и подмены ника. Белый список — только дополнительная мера.
- **UNIX control socket** должен оставаться во внутренней директории (`context.filesDir/control.sock`): на `/storage/emulated/0` (FUSE/sdcardfs) `AF_UNIX` невозможен (`EACCES`/`EPERM`). Путь передаётся в ядро абсолютным значением `SOULSHALE_ADMIN__CONTROL_SOCKET`. Данные сервера (миры, конфиги, логи, бэкапы) остаются в `getExternalFilesDir(null)/server`.
- **Пути в файловом браузере** проверяются через `resolveInside`: нельзя допускать выход за пределы `rootDir` (включая `..`, абсолютные пути, NUL-байты).
- **Секреты и локальные файлы** не коммитить: `local.properties`, ключи/keystore, `android/.gradle/`, `android/.kotlin/`, `android/build/`, `android/app/build/`, `*.apk`, `*.aab`, `target/`, `run/`.
- **`libsoulshale.so` в git отслеживается намеренно**, чтобы приложение собиралось и запускалось без отдельной Rust-сборки. Если вы изменили Rust-код, пересоберите release-бинарник и замените `android/app/src/main/jniLibs/arm64-v8a/libsoulshale.so` (иначе APK будет содержать старое ядро).
- UI-строки в Android-приложении — на русском языке; стиль — Material 3 / Material You (динамические цвета + статические палитры). Сохраняйте единый стиль экранов и существующие паттерны Compose.
- Не ломайте upstream-поведение вне Android: изменения в общих крейтах минимальны и по возможности закрыты `#[cfg(target_os = "android")]`.

## Локальное окружение (Windows, машина разработчика)

Все тулчейны и кэши должны находиться на диске `D:`; на `C:` новые файлы и кэши не создавать. `JAVA_HOME`/`org.gradle.java.home` для Gradle — JDK 21, для сборочных скриптов Rust (`SOULSHALE_JAVA_HOME`) — JDK 25.

Типичные пути этой машины:

- проект: `D:\dev\soulshale`
- Rust: `RUSTUP_HOME=D:\dev\rustup`, `CARGO_HOME=D:\dev\cargo`, `CARGO_TARGET_DIR=D:\build\soulshale-android`, `cargo-ndk` в `D:\dev\cargo\bin`
- Android SDK: `D:\Android\Sdk`, NDK r28c: `D:\Android\Sdk\ndk\28.2.13676358`
- Gradle: `GRADLE_USER_HOME=D:\dev\gradle`, `ANDROID_USER_HOME=D:\temp\android-home`
- JDK 21: `C:\Program Files\Eclipse Adoptium\jdk-21.0.11.10-hotspot` (Gradle, sdkmanager)
- JDK 25: `C:\Program Files\Eclipse Adoptium\jdk-25.0.3.9-hotspot` (`SOULSHALE_JAVA_HOME` для Rust-сборки)
- кэш Soulshale: `SOULSHALE_CACHE_DIR=D:\cache\soulshale`
- временные/пользовательские каталоги: `TEMP=D:\temp`, `TMP=D:\temp`, `LOCALAPPDATA=D:\temp\localappdata`, `APPDATA=D:\temp\roaming`, `JAVA_TOOL_OPTIONS=-Duser.home=D:\temp\userhome`

В каждом новом shell-вызове переменные окружения задавайте явно (после смены `PATH` в текущей сессии он не обновляется).

## Сборка

### Rust-ядро

```powershell
$env:RUSTUP_HOME = 'D:\dev\rustup'
$env:CARGO_HOME = 'D:\dev\cargo'
$env:CARGO_TARGET_DIR = 'D:\build\soulshale-android'
$env:TEMP = 'D:\temp'; $env:TMP = 'D:\temp'; $env:LOCALAPPDATA = 'D:\temp\localappdata'
$env:ANDROID_HOME = 'D:\Android\Sdk'
$env:ANDROID_NDK_HOME = 'D:\Android\Sdk\ndk\28.2.13676358'
$env:SOULSHALE_JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-25.0.3.9-hotspot'
$env:SOULSHALE_CACHE_DIR = 'D:\cache\soulshale'
$env:PATH = 'D:\dev\cargo\bin;' + $env:PATH
Set-Location 'D:\dev\soulshale'

# быстрая проверка
cargo ndk -t arm64-v8a check -p soulshale

# release-сборка (занимает ~20+ минут)
cargo ndk -t arm64-v8a build --release -p soulshale
Copy-Item 'D:\build\soulshale-android\aarch64-linux-android\release\soulshale' `
  'D:\dev\soulshale\android\app\src\main\jniLibs\arm64-v8a\libsoulshale.so' -Force
```

Требование к линковке: 16-КиБ page size для Android 15+ (`-C link-arg=-Wl,-z,max-page-size=16384` для `aarch64-linux-android`); на машине разработчика он задан в `D:\dev\cargo\config.toml`, при сборке на другой машине добавьте его в cargo-конфиг.

### Android-приложение

```powershell
$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-21.0.11.10-hotspot'
$env:GRADLE_USER_HOME = 'D:\dev\gradle'
$env:ANDROID_HOME = 'D:\Android\Sdk'
$env:ANDROID_NDK_HOME = 'D:\Android\Sdk\ndk\28.2.13676358'
$env:ANDROID_USER_HOME = 'D:\temp\android-home'
$env:TEMP = 'D:\temp'; $env:TMP = 'D:\temp'; $env:LOCALAPPDATA = 'D:\temp\localappdata'; $env:APPDATA = 'D:\temp\roaming'
$env:JAVA_TOOL_OPTIONS = '-Duser.home=D:\temp\userhome'
$env:PATH = "$env:JAVA_HOME\bin;D:\Android\Sdk\platform-tools;" + $env:PATH
Set-Location 'D:\dev\soulshale\android'
.\gradlew.bat assembleDebug --console=plain --no-daemon
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

`android/gradle.properties` содержит машино-зависимый `org.gradle.java.home` (JDK 21); при переносе на другую машину поправьте путь или удалите строку, если `JAVA_HOME` уже правильный.

Предупреждения `Unable to strip ... libsoulshale.so` и deprecated-иконки (`Icons.Filled.ArrowBack`, `KeyboardArrowRight`, `List`) — не ошибки.

## Протокол control socket

Документация: `docs/control-socket.md`. Сокет — UNIX domain socket, строки JSON:

- запрос: `{"id": 1, "op": "state" | "run" | "query" | "save" | "backup" | "export" | "stop", ...}`
- ответ: `{"id": 1, "ok": true, ...}`; ошибка: `{"id": 1, "ok": false, "error": "..."}`
- события: `{"event": "players" | "stopping" | "sleep" | "wake", ...}`
- `run` принимает `line` и `source: "console"`; `query` — `what: "ops" | "whitelist" | "bans" | "difficulty" | "gamerules" | ...`.

`ServerEngine.request()` сопоставляет ответы по `id`; `applyState()` не должен перезаписывать `STOPPING` состояниями `starting`/`awake`; `startPollingLocked()` опрашивает `state` каждые 1,5 с, пока процесс жив. После `stop` / `kill` дожидайтесь завершения процесса и обновления состояния.

## Что проверять после изменений

1. `cargo check` / `cargo ndk -t arm64-v8a check -p soulshale` (если менялся Rust).
2. `.\gradlew.bat assembleDebug` (если менялся Kotlin/ресурсы/бинарник).
3. Установка на устройство/эмулятор и ручная проверка:
   - первый запуск: диалог EULA, запись `eula.txt`;
   - запуск сервера, переход `STARTING → RUNNING` без зависания, появление `control.sock` в `filesDir`;
   - консоль: команда `/list`, `/say`, `/stop`; дашборд: TPS/MSPT/игроки/чанки;
   - игроки: онлайн, ops, whitelist, bans;
   - файлы сервера: навигация, просмотр `server.properties`/`soulshale.toml`/`logs/latest.log`, экспорт копии;
   - мир: сохранение, бэкап, восстановление при остановленном сервере;
   - остановка сервера и уведомление foreground-сервиса; работа при выключенном экране;
   - подключение клиентом Minecraft по `IP:25565` (проверка `online-mode`).
4. Для подключения по сети: `adb forward tcp:25565 tcp:25565` или прямой IP телефона; status ping можно проверить `python D:\temp\mcping.py <ip> 25565`.

## Git

- Ветка по умолчанию: `master`, remote `origin` — `https://github.com/Re-Date/soulshalevibed.git`.
- Коммиты — осмысленными сообщениями; не коммитить артефакты сборки и локальные файлы (см. `.gitignore` и `android/.gitignore`).
- Резервная копия исходников upstream (не трогать): `D:\backup\soulshale\soulshale-main` и `soulshale-main.zip`.
