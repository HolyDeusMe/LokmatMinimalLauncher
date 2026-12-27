# Minimal Watch Home

Минималистичный лаунчер для часов **Lokmat APPLLP Max** с экраном 640×480. Независимый проект, не связанный с Lokmat.

- [Скачать готовый APK — последний релиз](https://github.com/HolyDeusMe/LokmatMinimalLauncher/releases/latest)
- [English version](#english)

## Возможности

- Чёрный главный экран: время, дата, шаги, последний измеренный пульс и заряд батареи.
- Значок и статус зарядки; предупреждение о низком заряде при 15% и ниже.
- Telegram и камера, а также до пяти дополнительных ярлыков (всего до семи).
- Свайп вверх открывает сетку установленных приложений.
- Кнопка `+` добавляет ярлык. Кнопка `−`, затем повторное нажатие на выбранный ярлык удаляет его.
- Пользовательские ярлыки сохраняются после перезапуска.

Шаги и последнее значение пульса лаунчер читает из системных настроек, которые публикуют штатные приложения часов (`Settings.Secure`: `watchStep` и `watcherLastHart`). Это особенность прошивки Lokmat; на других устройствах или прошивках данные могут быть недоступны. Штатное приложение `com.hebs.mywatch3` лаунчер не изменяет и не заменяет.

## Установка APK

Скачайте APK из [последнего релиза](https://github.com/HolyDeusMe/LokmatMinimalLauncher/releases/latest), перенесите его на часы и установите. Для установки может потребоваться разрешить установку приложений из неизвестных источников.

APK подписан отладочным ключом и предназначен для тестирования, а не для публикации в Google Play. Установка приложения сама по себе **не назначает его лаунчером по умолчанию**.

## Сборка из исходников

Нужны JDK 17 и Android SDK. В PowerShell из каталога проекта выполните:

```powershell
.\gradlew.bat assembleDebug
```

APK появится в `app\build\outputs\apk\debug\app-debug.apk`. Установить через ADB и запустить, не меняя лаунчер по умолчанию:

```powershell
adb install -r .\app\build\outputs\apk\debug\app-debug.apk
adb shell am start -n com.deusme.lokmatlauncher/.MainActivity
```

Чтобы выбрать его лаунчером по умолчанию, используйте **Настройки Android → Приложения → Приложения по умолчанию → Главный экран**. Вернуться к штатному экрану можно там же.

## Лицензия

[MIT](LICENSE).

## English

A minimalist 640×480 Android launcher prototype for the **Lokmat APPLLP Max** smartwatch. This is an independent project and is not affiliated with Lokmat.

- [Download the latest APK release](https://github.com/HolyDeusMe/LokmatMinimalLauncher/releases/latest)

### Features

- Black dashboard with clock, date, steps, latest heart-rate reading, and battery level.
- Charging status and a low-battery warning at 15% or below.
- Telegram and camera shortcuts plus up to five user-selected apps (seven total).
- Swipe up to open the installed-app grid.
- Add shortcuts with `+`; tap `−`, then tap a custom shortcut again to remove it.
- Custom shortcuts persist across restarts.

Steps and the latest pulse value are read from system settings published by the watch's built-in apps (`Settings.Secure`: `watchStep` and `watcherLastHart`). This is Lokmat-firmware-specific and may not work on other devices or firmware. The vendor app `com.hebs.mywatch3` is left unchanged.

### Build

Requires JDK 17 and Android SDK:

```powershell
.\gradlew.bat assembleDebug
```

The APK is generated at `app\build\outputs\apk\debug\app-debug.apk`. The release APK is debug-signed for testing and is not intended for Google Play.

### License

[MIT](LICENSE).
