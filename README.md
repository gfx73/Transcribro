# Transcribro Whisper — локальное распознавание речи как системный сервис Android

Форк [soupslurpr/Transcribro](https://github.com/soupslurpr/Transcribro) для телефона
ASUS Zenfone 10 (Snapdragon 8 Gen 2, arm64-v8a, Android 13+). Пакет остаётся
`dev.soupslurpr.transcribro` и сохраняет роль системного
`android.speech.RecognitionService` (и клавиатуры IME). Распознавание идёт **локально**
через `whisper.cpp` на CPU + Silero VAD; модели **не входят в APK** и управляются из
приложения. Mac/Hex и сеть в распознавании не участвуют.

Реализовано по `SPEC.md` (исходник ТЗ лежит рядом: `../SPEC.md`).

## Что изменено относительно upstream

- **Язык и промпт.** В `lib/src/main/jni/whisper/jni.c` убран жёсткий `params.language = "en"`:
  язык (`"ru"`, `"auto"`, …), `initial_prompt` и число потоков (`n_threads`) приходят из
  приложения. `LibWhisper.transcribeData(...)` получил параметры `language`,
  `initialPrompt`, `numThreads`; добавлен `getTranscribedLanguage()`. GPU-бэкенд отключён
  (`use_gpu = false`) — сборка CPU-only.
- **Модели из файлов.** `WhisperContext.createContextFromFile(modelPath)` вместо asset;
  вшитая в APK `ggml-model-whisper-tiny.en-q8_0.bin` удалена. Каталог моделей
  (multi-lingual ggml, размеры и SHA-256 с Hugging Face `ggerganov/whisper.cpp`),
  скачивание, импорт через файловый пикер, проверка целостности, удаление, переключение
  активной модели без пересборки.
- **Сервис распознавания.** `rmsChanged` из PCM-буфера (для волны в Orchestrator),
  корректные `onStopListening` / `onCancel` / `onDestroy` с освобождением микрофона,
  обработка `ERROR_RECOGNIZER_BUSY` (с прошлым кодом второй запрос запускался поверх),
  настраиваемый авто-стоп по тишине (по умолчанию **выключен**), настраиваемая длина
  паузы-разделителя сегментов, частичные результаты = накопленный текст всех готовых
  сегментов, фильтр типичных галлюцинаций Whisper, предзагрузка модели во время записи,
  логи времени распознавания и RTF.
- **Настройки приложения:** «Speech Recognition (Whisper)» → «Recognition settings»
  (язык, initial prompt, потоки CPU, авто-стоп, длительность тишины) и «Models».
  `RecognizerIntent.EXTRA_LANGUAGE` от сторонних приложений (в т.ч. `en-US` от
  Orchestrator) игнорируется — язык всегда из настроек.
- **Сборка:** только `arm64-v8a`, NDK 27.2.12479018, JDK 17; release-APK подписывается
  release-keystore из secrets, а без него — debug-keystore (чтобы APK сразу ставился).
  GitHub Actions workflow собирает APK и гоняет unit-тесты.

## Сборка

GitHub Actions: `.github/workflows/build.yml` (ubuntu-latest, JDK 17, Android SDK
platform 36, build-tools 36.0.0, NDK 27.2.12479018, cmake 3.22.1, сабмодуль `whisper.cpp`).

1. Push в ветку `whisper-phone` или `main` (либо Actions → Build APK → Run workflow).
2. Run → артефакт **`transcribro-whisper-apk`**: `app-release.apk` + `app-debug.apk`.
   Отчёт unit-тестов — артефакт `unit-test-reports`.

Подпись release (опционально): secrets репозитория
`RELEASE_KEYSTORE_BASE64` (base64 от .jks), `RELEASE_KEYSTORE_PASSWORD`,
`RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`. Если секретов нет — release подписывается
отладочным ключом CI и всё равно пригоден для `adb install`.

Локальная сборка требует Android SDK (platform 36, build-tools 36.0.0, NDK 27.2.12479018,
cmake 3.22.1) и JDK 17: `./gradlew assembleRelease` (или `assembleDebug`).

## Установка на Zenfone 10

```bash
# Если установлен оригинальный Transcribro из Accrescent — подписи разные,
# его нужно предварительно удалить (иначе INSTALL_FAILED_UPDATE_INCOMPATIBLE):
adb uninstall dev.soupslurpr.transcribro

adb install -r app-release.apk
```

1. Первый запуск: примите privacy policy и license, на экране **Start** выдайте
   приложению разрешение на микрофон (оно нужно самому сервису, даже когда микрофон
   запрашивает Orchestrator).
2. Установите модель: **Settings → Speech Recognition (Whisper) → Models** — скачайте
   или импортируйте `.bin` (см. ниже).
3. Включите сервис (см. «Выбор сервиса распознавания»).

## Модели

Все модели многоязычные (не `.en`). Список в приложении и размеры/SHA-256:

| Файл | Размер | Назначение |
| --- | --- | --- |
| `ggml-large-v3-turbo-q5_0.bin` | 574 041 195 Б (~547 МБ) | **рекомендуется по умолчанию**: качество близко к q8, меньше RAM/быстрее |
| `ggml-large-v3-turbo-q8_0.bin` | 874 188 075 Б (~834 МБ) | максимум качества, ближе всего к Hex; тяжелее |
| `ggml-small-q8_0.bin` | 264 464 607 Б (~252 МБ) | запасная/быстрая; слабее на русском с терминами |
| `ggml-small-q5_1.bin` | 190 085 487 Б (~181 МБ) | самая лёгкая запасная |
| `ggml-medium-q5_0.bin` | 539 212 467 Б (~514 МБ) | не приоритет (хуже/медленнее turbo) |

SHA-256 всех пяти прописаны в
`app/src/main/kotlin/dev/soupslurpr/transcribro/models/WhisperModelCatalog.kt` и
проверяются при скачивании и по кнопке **Verify**.

### Скачать в приложении

Models → **Download** у нужной модели. Скачивание идёт в внутренний каталог
`filesDir/models`, прогресс виден на экране; после загрузки проверяются размер,
заголовок `ggml` и SHA-256, затем файл атомарно переименовывается. Не докачанный файл —
`.part` (не отображается). После первой установленной модели она становится активной.

### `adb push` и переключение без UI

Каталоги моделей:

- внутренний: `/data/data/dev.soupslurpr.transcribro/files/models/` (для debug-сборки
  пакет `dev.soupslurpr.transcribro.debug`);
- внешний (доступен для `adb push` без root): `/sdcard/Android/data/dev.soupslurpr.transcribro/files/models/`.

```bash
# 1) закинуть модель во внешний каталог приложения
adb push ggml-large-v3-turbo-q5_0.bin \
  /sdcard/Android/data/dev.soupslurpr.transcribro/files/models/

# 2) выбрать её активной без UI — или открыть Settings → … → Models и нажать Use
adb shell "echo ggml-large-v3-turbo-q5_0.bin > \
  /sdcard/Android/data/dev.soupslurpr.transcribro/files/models/active.txt"
```

Активная модель определяется так:

1. имя из `active.txt` (сначала внутренний каталог, затем внешний), если файл существует;
2. иначе — авто-выбор по приоритету каталога: `large-v3-turbo-q5_0` → `large-v3-turbo-q8_0`
   → `small-q8_0` → `small-q5_1` → `medium-q5_0`;
3. иначе — самый большой `.bin` из установленных.

Файл во внешнем каталоге используется напрямую (копировать не обязательно). Импорт
через **Import .bin file** копирует выбранный файл во внутренний каталог и проверяет
заголовок `ggml`.

## Настройки распознавания

**Settings → Speech Recognition (Whisper) → Recognition settings**:

- **Language**: `Russian (fixed)` (по умолчанию, `ru`) — основной режим; `Auto-detect` —
  автоопределение на каждом сегменте (медленнее, может ошибаться на коротких фразах);
  `English (fixed)`. Значение `EXTRA_LANGUAGE` из интента игнорируется.
- **Initial prompt**: подсказка декодеру со списком терминов и англицизмов (по умолчанию
  «Диктовка на русском языке с техническими терминами и англицизмами: git, коммит, пуш,
  рефакторинг, деплой, пул-реквест, PR, …»). Можно изменить/очистить/сбросить.
- **CPU threads**: 1–8, по умолчанию 4 (`sched` на Snapdragon 8 Gen 2; 4 — разумный
  баланс скорость/нагрев).
- **Stop recognition after silence**: по умолчанию **выключено** — длинная диктовка с
  паузами не обрывается, сессию завершает вызывающее приложение (`stopListening`).
  Включение возвращает поведение «финал после паузы».
- **Silence duration**: 0.5–15 с, по умолчанию 3 с. Управляет и авто-стопом, и разбиением
  речи на сегменты (от этого зависит, как часто появляются partial-результаты).

Per-request override (как в upstream, для клавиатуры и своих клиентов):
`EXTRA_AUTO_STOP` (`dev.soupslurpr.transcribro.EXTRA_AUTO_STOP`, boolean) и
`EXTRA_AUTO_STOP_SILENCE_MS` (`dev.soupslurpr.transcribro.EXTRA_AUTO_STOP_SILENCE_MS`, int).

## Выбор сервиса распознавания

Сохраните исходное значение, чтобы вернуться к Google:

```bash
adb shell settings get secure voice_recognition_service
# например: com.google.android.tts/com.google.android.speech.helper.GoogleRecognitionService
```

Включить наш сервис:

```bash
adb shell settings put secure voice_recognition_service \
  dev.soupslurpr.transcribro/.recognitionservice.MainRecognitionService
```

Для debug-сборки:

```bash
adb shell settings put secure voice_recognition_service \
  dev.soupslurpr.transcribro.debug/dev.soupslurpr.transcribro.recognitionservice.MainRecognitionService
```

Проверить: `adb shell settings get secure voice_recognition_service`.

Через UI: Настройки → Система → Языки и ввод → Голосовой ввод (на Zenfone 10 путь может
отличаться; проверьте фактический — сервис называется «Transcribro Whisper Speech
Recognition»).

Вернуть Google: выбрать «Google Speech Services» / «Speech Recognition & Synthesis» в
том же меню, либо восстановить сохранённое значение:

```bash
adb shell settings put secure voice_recognition_service <исходное_значение>
# или сбросить на системный выбор:
adb shell settings delete secure voice_recognition_service
```

Дополнительно к коду: в манифест добавлены `INTERNET` (скачивание моделей),
`FOREGROUND_SERVICE` и `FOREGROUND_SERVICE_MICROPHONE` (сервис объявлен с
`foregroundServiceType="microphone"`).

## Orchestrator (expo-speech-recognition)

Патч Orchestrator не нужен — он работает с системным `SpeechRecognizer`:

- `SpeechRecognizer.isRecognitionAvailable(context) == true`, пока наш сервис выбран в
  `voice_recognition_service`;
- `onReadyForSpeech` → `readyForSpeech` сразу после старта записи (модель прогревается
  параллельно);
- `onBeginningOfSpeech` / `onEndOfSpeech` — от Silero VAD;
- `onRmsChanged` — уровень из PCM (диапазон -2..10, как ожидает API);
- `onPartialResults` — накопленный текст всех готовых сегментов (с заменой, как у
  системного распознавателя); по умолчанию приходит только если клиент передал
  `EXTRA_PARTIAL_RESULTS=true` (expo-speech-recognition передаёт);
- `onResults` — финальный текст при `stopListening` (тап-стоп) или при авто-стопе, если
  он включён;
- `cancel` — сессия отменяется без callback'ов, микрофон освобождается;
- повторный `startListening` во время активной записи → `ERROR_RECOGNIZER_BUSY`;
- нет установленной модели / ошибка загрузки модели → `ERROR_CLIENT`, ошибка аудио →
  `ERROR_AUDIO`.
- `continuous: true` + `interimResults: true` поддерживаются как накопление сегментов;
  `addsPunctuation`, `contextualStrings`, `volumeChangeEventOptions` — на стороне
  Orchestrator; язык на распознавание берётся из настроек приложения (ru).

## Логи, замеры, диагностика

```bash
adb logcat -s TranscribroRecognition
```

В логах:

- `Starting recognition: model=…, language=…, threads=…, autoStop=…, silenceMs=…, partial=…`;
- `Whisper model loaded: …`;
- `Segment N: audio=<ms>, transcribe=<ms>, rtf=<x.xx>, language=…, chars=…, text="…"` —
  по `transcribe` и `audio` считается RTF для коротких/средних/длинных фраз;
- `Final result: <N> chars`;
- ошибки VAD/модели/аудио.

Память и нагрев (на подключённом телефоне):

```bash
adb shell dumpsys meminfo dev.soupslurpr.transcribro | grep -E 'TOTAL|Native|Java|Graphics'
adb shell dumpsys battery | grep -E 'temperature|level'
```

Замеры из SPEC §7.9 (время 3 с / 10 с / 30 с для large-v3-turbo q5_0/q8_0 и small q8_0,
пиковая RAM, субъективное качество) выполняются на реальном телефоне: сравните поле
`transcribe` в логе для фразы нужной длины и `Native`/`TOTAL` в `meminfo`. В CI или без
телефона эти цифры не получить; модель по умолчанию (q5_0) выбрана как компромисс, при
неприемлемой задержке переключитесь на q8_0/q4 или `small-q8_0` в Models.

## Приёмка (SPEC §7)

Автоматизировано в репозитории:

- `./gradlew testDebugUnitTest` (запускается в CI): RMS-уровень, фильтр галлюцинаций и
  сборка сегментов, нормализация настроек (язык ru/auto, потоки, тишина), каталог
  моделей (размеры/SHA-256/URL, многоязычность, приоритет авто-выбора).
- `app/src/androidTest/.../RecognitionServiceRegistrationTest.kt` — проверка регистрации
  сервиса (exported, permission RECORD_AUDIO, foregroundServiceType=microphone,
  component name, `isRecognitionAvailable()` при выбранном сервисе). Запуск с телефоном:
  `./gradlew connectedDebugAndroidTest`.

Ручные пункты на Zenfone 10 (после установки APK):

1. APK собирается в Actions и ставится `adb install -r` — CI-сборка обязана быть зелёной.
2. Сервис виден в системных настройках и выбирается без root (или через `settings put`).
3. После выбора сервиса микрофон в Orchestrator активен; в списке сервисов нет Google.
4. Фраза на русском (5–10 слов) появляется в поле ввода Orchestrator.
5. «Сделай рефакторинг и запушь в git» — английские слова не потеряны (при искажении
   поправьте initial prompt в настройках).
6. Диктовка 20–30 с с паузами (авто-стоп выключен) не обрывается, сегменты не теряются.
7. Удержание/тап-ту-стоп работают; отмена и сворачивание освобождают микрофон
   (в логе нет продолжения записи, `dumpsys media.audio_flinger`/индикатор микрофона
   гаснет).
8. Смена модели в Models (или `adb push` + `active.txt`) подхватывается без пересборки:
   в логе `Starting recognition: model=<новое имя>`.
9. Замеры 3/10/30 с — см. раздел «Логи, замеры».
10. Тишина/пустая запись → пустой результат (`Final result: 0 chars`) без зависания в
    «recording»: авто-стоп выключен, поэтому завершение — по `stop` от клиента.
11. Возврат на Google Speech Services восстанавливает штатное поведение.

## Известные ограничения

- Распознавание **batch**: partial-результаты появляются после окончания сегмента
  (пауза ≥ silence duration), а не пословно в реальном времени.
- Скорость `large-v3-turbo` на Snapdragon 8 Gen 2 не измерялась в этом окружении;
  заложены настройки потоков и быстрый fallback `small`.
- Фильтр галлюцинаций — эвристика по точным известным фразам (`Продолжение следует…`,
  `Субтитры сделал DimaTorzok`, `Thank you for watching`, `[BLANK_AUDIO]`, …); VAD
  дополнительно отсекает тишину.
- Интерфейс приложения на английском (на распознавание не влияет).
- `applicationId` оставлен `dev.soupslurpr.transcribro`, чтобы совпадала команда
  `voice_recognition_service` из ТЗ; с оригиналом из Accrescent конфликтует по подписи.
- Сборка только `arm64-v8a`; x86_64/эмулятор и armeabi-v7a не собираются.

## Лицензии

Форк распространяется под той же ISC-лицензией Transcribro (© soupslurpr); уведомления
`LICENSE.txt`, `LICENSE.whisper.cpp.txt`, `LICENSE.openai-whisper.txt`,
`LICENSE.silero-vad.txt` сохранены в репозитории. `whisper.cpp` (MIT, © ggml) подключён
сабмодулем, модели Whisper — MIT (OpenAI).
