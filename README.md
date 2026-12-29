# Minimal Watch Home

Минималистичный лаунчер для часов **Lokmat APPLLP Max** с экраном 640×480. Независимый проект, не связанный с Lokmat.

- [Скачать готовый APK — последний релиз](https://github.com/HolyDeusMe/LokmatMinimalLauncher/releases/latest)
- [English version](#english)

## Возможности

- Чёрный главный экран: время, дата, шаги, последний измеренный пульс и заряд батареи.
- Нажатие на время открывает приложение часов.
- Значок и статус зарядки; предупреждение о низком заряде при 15% и ниже.
- Камера закреплена по умолчанию; можно добавить до шести приложений (всего до семи ярлыков), в том числе Telegram, если он установлен.
- Свайп вверх открывает сетку установленных приложений.
- Список приложений можно переключать между сортировкой по алфавиту и ручным порядком; приложения объединяются в переименовываемые папки перетаскиванием.
- Долгое нажатие открывает действия; «Переместить» включает перенос приложения или папки перетаскиванием.
- Кнопка `+` добавляет ярлык. Кнопка `−`, затем повторное нажатие на выбранный ярлык удаляет его.
- Пользовательские ярлыки сохраняются после перезапуска.

Шаги лаунчер считает по системному датчику шагомера, сохраняет дневной результат и сбрасывает его при смене даты. Последнее значение пульса читает из `Settings.Secure` (`watcherLastHart`). Эти источники зависят от прошивки Lokmat; на других устройствах или прошивках данные могут быть недоступны. Штатное приложение `com.hebs.mywatch3` лаунчер не изменяет и не заменяет.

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
- Tap the time to open Clock.
- Charging status and a low-battery warning at 15% or below.
- Camera is pinned by default; add up to six apps (seven shortcuts total), including Telegram if installed.
- Swipe up to open the installed-app grid.
- Switch the app drawer between alphabetical and manual order; create named folders by dragging apps together.
- Long-press an item for actions; choose “Move” to drag an app or folder.
- Add shortcuts with `+`; tap `−`, then tap a custom shortcut again to remove it.
- Custom shortcuts persist across restarts.

Steps are counted from the system step-counter sensor, saved as a daily total, and reset when the local date changes. The latest pulse value is read from `Settings.Secure` (`watcherLastHart`). These sources are Lokmat-firmware-specific and may not work on other devices or firmware. The vendor app `com.hebs.mywatch3` is left unchanged.

### Build

Requires JDK 17 and Android SDK:

```powershell
.\gradlew.bat assembleDebug
```

The APK is generated at `app\build\outputs\apk\debug\app-debug.apk`. The release APK is debug-signed for testing and is not intended for Google Play.

### License

[MIT](LICENSE).

## Важно

Проект создан с помощью ИИ. Используйте программу на свой риск. Автор не несёт ответственности за сбои, повреждение устройства, потерю данных или иной ущерб, возникший в результате установки или использования. Программа предоставляется «как есть», без каких-либо гарантий.

## Disclaimer

This project was created with the assistance of AI. Use it at your own risk. The author is not responsible for device malfunctions, damage, data loss, or other consequences arising from installation or use. The software is provided “as is”, without warranties.
