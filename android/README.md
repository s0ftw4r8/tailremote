# TailRemote for Android

Нативное Android-приложение (Kotlin + WebView) для подключения к TailRemote-хосту
на macOS, Windows или Linux через Direct Network (LAN / VPN) или Tailscale.

## Возможности

- Ввод ссылки на компьютер (`http://192.168.x.x:7444/t/<token>`) или адреса `host:port`.
- Сканирование QR-кода из окна TailRemote (камера).
- Поддержка ссылок `HTTP://.../T/<token>` (QR-код), `/t/<token>` и `?token=<token>`.
- Список недавних подключений (до 8) с возможностью удаления.
- Полноэкранный веб-вьюер с поддержкой touch-режима, fullscreen-видео, выбора файлов
  и экранной клавиатуры.
- Открытие ссылок `tailremote://...` из других приложений.
- Разрешён HTTP (cleartext) для Direct Network в локальной сети.

## Сборка

Требования:

- JDK 17
- Android SDK с `platforms;android-35` и `build-tools;35.0.0`
- Переменная окружения `ANDROID_HOME` (или файл `local.properties` с `sdk.dir=...`)

```bash
cd android
./gradlew assembleDebug
```

На Windows:

```bat
cd android
gradlew.bat assembleDebug
```

Готовый APK: `android/app/build/outputs/apk/debug/app-debug.apk`.

Установка на подключённое устройство:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Release-сборка подписывается стандартным образом через `signingConfigs` в
`app/build.gradle.kts` (в репозитории ключ не хранится).

## Как подключиться

1. Запустите TailRemote на компьютере и откройте вкладку **LAN / VPN** (Direct Network).
2. На телефоне откройте TailRemote и нажмите **Сканировать QR-код** либо вставьте
   ссылку из поля **Access token** / кнопки копирования ссылки.
3. После подключения откроется удалённый рабочий стол.

## Структура

- `app/src/main/java/com/reddawn/tailremote/MainActivity.kt` — стартовый экран,
  ввод/нормализация ссылки, QR-сканер, история подключений.
- `app/src/main/java/com/reddawn/tailremote/ViewerActivity.kt` — WebView-вьюер
  с полноэкранным режимом и обработкой ошибок.
- `app/src/main/res/` — тёмная тема, строки (en / ru), иконка.
