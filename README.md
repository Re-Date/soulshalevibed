# Soulshale для Android

(шатаут ту https://github.com/hthoene/soulshale)

Этот репозиторий содержит исходный код ядра **Soulshale** (открытый Minecraft-сервер на Rust, версия `0.1.0-beta.33`, лицензия Apache-2.0) и Android-приложение-контроллер `dev.soulshale.controller` на Kotlin + Jetpack Compose в стиле Material You.

Приложение позволяет запускать полноценный сервер Soulshale прямо на Android-телефоне (arm64) **без Java** и управлять им: смотреть метрики, выполнять команды в консоли, управлять игроками и белым списком, делать резервные копии мира, просматривать файлы сервера и менять настройки.

## Что лежит в репозитории

| Путь | Назначение |
| --- | --- |
| `crates/` | Rust-workspace Soulshale: ядро сервера, сеть, мир, команды, плагины и т. д. |
| `crates/soulshale/src/main.rs` | Точка входа сервера; Android-дефолты (`android_defaults`) и выбор пути control-сокета. |
| `crates/soulshale/src/settings.rs` | CLI `settings get` / `settings set` для чтения и записи настроек сервера из приложения. |
| `android/` | Android-проект (Gradle 8.14.9, AGP 8.13.2, Kotlin 2.2.21, Compose BOM 2025.10.01). |
| `android/app/src/main/java/dev/soulshale/controller/` | Kotlin-код контроллера: `ServerEngine`, `ServerService`, экраны Compose. |
| `android/app/src/main/jniLibs/arm64-v8a/libsoulshale.so` | Собранный release-бинарник ядра Soulshale для `aarch64-linux-android`. |
| `docs/` | Документация upstream Soulshale (control socket, конфигурация, плагины). |
| `AGENTS.md` | Практические инструкции для разработчиков и AI-агентов по сборке и изменению проекта. |

## Как это работает

1. **Ядро как нативный процесс.** Rust-бинарник собирается под `aarch64-linux-android` через `cargo ndk` и упаковывается в APK как `libsoulshale.so` (`useLegacyPackaging = true`). Android распаковывает его в `nativeLibraryDir`, откуда приложение запускает его как дочерний процесс:
   ```
   libsoulshale.so run --dir <внешняя папка сервера>
   ```
2. **Данные сервера** (миры, `server.properties`, `soulshale.toml`, логи, бэкапы, `eula.txt`) хранятся во внешней папке приложения:
   ```
   /storage/emulated/0/Android/data/dev.soulshale.controller/files/server
   ```
   Пользователь может открыть её файловым менеджером или через встроенный браузер файлов.
3. **Control socket.** Управление идёт через UNIX domain socket (`control.sock`) по протоколу JSON-lines: `state`, `run`, `query`, `save`, `backup`, `export`, `stop` и события (`players`, `stopping`, `sleep`, `wake`). Сокет создаётся во **внутренней** директории приложения (`context.filesDir/control.sock`), потому что эмулируемое внешнее хранилище (`/storage/emulated/0`, FUSE/sdcardfs) не поддерживает `AF_UNIX`. Абсолютный путь передаётся ядру через переменную окружения `SOULSHALE_ADMIN__CONTROL_SOCKET`.
4. **Фоновый режим.** `ServerService` — foreground-сервис с постоянным уведомлением (статус, кнопка «Остановить»), удерживает `PARTIAL_WAKE_LOCK` и `WifiLock`, чтобы сервер работал при выключенном экране.
5. **Синхронизация состояния.** `ServerEngine` опрашивает `state` каждые 1,5 с и обновляет `EngineState` (фаза, игроки, TPS/MSPT, чанки, сущности), поэтому переход `STARTING → RUNNING` происходит без участия UI.

## Возможности приложения

- **Дашборд:** статус сервера, запуск/остановка, адрес для подключения по локальной сети (копируется нажатием), TPS/MSPT/игроки/чанки, предупреждение об оптимизации батареи, последние строки лога.
- **Консоль:** вывод сервера в реальном времени, отправка команд, очистка.
- **Игроки:** онлайн, операторы, белый список, баны, сложность, игровые правила.
- **Мир:** сохранение мира, создание бэкапа, экспорт мира в ZIP, список и восстановление бэкапов.
- **Файлы сервера:** встроенный файловый браузер с просмотром текстовых файлов (до 256 КиБ) и сохранением копии через системный выбор файла (SAF).
- **Логи:** поток вывода сервера и чтение `logs/latest.log`.
- **Настройки:** MOTD, имя мира, сид, режим игры, сложность, профиль, максимум игроков, дальности обзора/симуляции, белый список; тема (системная/светлая/тёмная), динамические цвета Material You и 4 статические палитры.
- **EULA:** диалог принятия Minecraft EULA перед первым запуском, запись `eula.txt`.
- **Безопасность:** `online-mode=true` по умолчанию (проверка лицензии Mojang и защита от входа под чужим ником); белый список — дополнительная мера.

## Особенности Android-порта

- В `main.rs` для `target_os = "android"` описаны дефолты, отключающие автообновление, плагины/OpenBukkit и спящий режим; плагины и sleep принудительно выключены.
- В платформенные крейты добавлены `cfg(target_os = "android")` для лимитов, сети, потоков, стека и событий.
- Подкоманда `soulshale settings get|set <json> --dir <path>` позволяет приложению читать и сохранять настройки без Java.
- В release-сборке используется выравнивание ELF-сегментов 16 КиБ (`-C link-arg=-Wl,-z,max-page-size=16384`), совместимое с Android 15+ на 16-КиБ страницах памяти.

## Ограничения

- **Плагины Spigot/Paper** (OpenBukkit Layer) на Android сейчас не поддерживаются: официальный OpenBukkit Layer не поставляется под `aarch64-linux-android` и требует Java 25 (desktop JRE). Нативные `.so`-плагины на Android также отключены.
- Сервер собирается только под `arm64-v8a`; Java внутри APK нет.
- Это не официальный продукт Mojang/Microsoft. Minecraft — торговая марка Mojang AB; для запуска сервера необходимо принять Minecraft EULA.

## Сборка

### 1. Ядро (Rust)

Нужны: Rust (stable, версия из `rust-toolchain.toml`), `cargo-ndk`, Android NDK r28c (`28.2.13676358`), JDK 25 (переменная `SOULSHALE_JAVA_HOME` для сборочных скриптов).

```powershell
$env:ANDROID_HOME = '<путь к Android SDK>'
$env:ANDROID_NDK_HOME = '<путь к Android SDK>\ndk\28.2.13676358'
$env:SOULSHALE_JAVA_HOME = '<путь к JDK 25>'
cargo ndk -t arm64-v8a build --release -p soulshale
Copy-Item target/aarch64-linux-android/release/soulshale android/app/src/main/jniLibs/arm64-v8a/libsoulshale.so -Force
```

Проверка без полной сборки: `cargo ndk -t arm64-v8a check -p soulshale`.

### 2. Приложение (Android)

Нужны: JDK 21 для Gradle (в `android/gradle.properties` указан `org.gradle.java.home` — на другой машине поправьте путь или удалите строку, если `JAVA_HOME` уже указывает на JDK 21), Android SDK с платформой 36.

```powershell
Set-Location android
.\gradlew.bat assembleDebug
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

Готовый APK: `android/app/build/outputs/apk/debug/app-debug.apk`.

## Лицензия и благодарности

- Soulshale распространяется под лицензией Apache-2.0 (см. `LICENSE` и `NOTICE`).
- Android-контроллер и порт ядра для Android подготовлены в этом репозитории на основе исходников Soulshale.
- Макет интерфейса вдохновлён [MCSS RemotePanel](https://github.com/mcserversoft/RemotePanel) (MIT), реализован средствами Material You / Material 3.
