# Mind Trace

## ЛР4 · Android и Desktop

В корне репозитория выполняйте команды PowerShell. Нужны JDK 21, Docker Desktop с Linux containers и для Android SDK 35 с Build Tools 35.0.0 и Platform Tools. Проект клиента находится в `client`, Gradle Wrapper общий с backend.

### Локальный стенд без внешнего LLM

Если файла .env ещё нет, создайте его один раз.

```powershell
if (!(Test-Path .env)) {
    "DB_PASSWORD=$([guid]::NewGuid().ToString('N'))`nJWT_SECRET=$([guid]::NewGuid().ToString('N'))$([guid]::NewGuid().ToString('N'))" | Set-Content .env -Encoding ascii
}
docker --context desktop-linux compose -f compose.yaml -f compose.demo.yaml up -d --build --wait
docker --context desktop-linux compose -f compose.yaml -f compose.demo.yaml ps
curl.exe http://127.0.0.1:8080/health
```

В командах с Docker на Windows используйте контекст desktop-linux, если DOCKER_HOST указывает на недоступный localhost:2375. На Linux опустите `--context desktop-linux`. При первом старте требуется интернет для зависимостей и модели распознавания речи. У демонстрационного стенда шесть сервисов. Локальный HTTP-сервис fixture подставляет ответы из тестов ЛР3 вместо вызовов LLM. Поддерживаемый текст приведён в [сценариях](USE_CASES.md). Сервер хранит данные в PostgreSQL. Для остановки используйте ту же команду Compose с `down` вместо `up -d --build --wait`.

### Desktop

```powershell
.\gradlew.bat -p client run
```

На Linux используйте `sh gradlew -p client run`. Клиент автоматически подключается к http://127.0.0.1:8080. Создайте аккаунт в приложении, указав email и пароль от 12 символов. Подтверждение почты не требуется. Для синхронизации войдите на телефоне под тем же аккаунтом и обновите список.

### Android

Откройте client в Android Studio с Gradle JDK 21 или задайте ANDROID_HOME и выполните команды ниже. Для SDK в стандартной папке замените первую строку на `$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"`. В копии SDK установлен в .sdk. Подключите телефон с Android 8 или новее и включённой отладкой по USB.

```powershell
$env:ANDROID_HOME = "$PWD\.sdk"
$adb = "$env:ANDROID_HOME\platform-tools\adb.exe"
.\gradlew.bat -p client assembleDebug
& $adb devices
& $adb reverse tcp:8080 tcp:8080
& $adb install -r client/build/outputs/apk/debug/MindTraceClient-debug.apk
& $adb shell am start -n io.mindtrace.client/.MainActivity
```

При USB-пробросе подходит стандартная сборка. После переподключения повторите adb reverse. Для эмулятора без проброса добавьте к команде сборки параметр `"-PmindTraceApi=http://10.0.2.2:8080"`. HTTP разрешён для учебного запуска в локальной сети. На сервере используйте HTTPS.

### Сервер для демонстрации ×1,2

На VPS с Docker Engine и Compose v2 разместите репозиторий. Укажите A-запись домена на адрес VPS, откройте входящие TCP 80 и 443. В корне новой копии создайте отдельный .env, заменив имя узла на своё.

```sh
umask 077
test -e .env || printf 'DOMAIN=%s\nDB_PASSWORD=%s\nJWT_SECRET=%s\n' demo.example.org "$(openssl rand -hex 24)" "$(openssl rand -hex 32)" > .env
docker compose -f compose.yaml -f compose.demo.yaml -f compose.server.yaml up -d --build --wait
curl https://demo.example.org/health
```

Caddy получает сертификат и передаёт запросы приложению по внутренней сети Docker. Для удалённого API добавьте `"-PmindTraceApi=https://demo.example.org"` к командам Gradle для assembleDebug и run, подставив свой домен. Установите пересобранный APK. Отключите USB, выберите мобильный интернет и повторите сценарии. Тестовые аккаунты локального стенда и сервера создаются отдельно. Заглушка остаётся включённой для защиты без внешних затрат.

### Устройство клиента

В commonMain находятся экраны Compose Material 3, состояние Model, проверки ввода и вызовы REST. В jvmShared обе платформы используют HttpURLConnection с таймаутами и Dispatchers.IO. Состояние изменяется в основном потоке. На Android ViewModel переживает пересоздание Activity при смене ориентации. После завершения процесса нужен повторный вход. На Desktop модель живёт в окне. Токен хранится в памяти. Повторные нажатия блокируются на время запроса. Для повторной отправки ответа после обрыва используется тот же UUID.

[Сценарии защиты](USE_CASES.md) · [Снимки экранов](screens/). Файлы android-* сняты на телефоне, остальные на Desktop.
## Запуск ЛР2 и ЛР3

Для локального запуска нужны Docker и Compose v2. Создайте `.env` по `.env.example` и заполните `DB_PASSWORD` и `JWT_SECRET`. Для ручной проверки с LLM задайте `LLM_ENDPOINT`, `LLM_MODEL` и `LLM_API_KEY`. Для нестандартного таймаута провайдера задайте `AI_TIMEOUT_SECONDS` немного больше `LLM_TIMEOUT_SECONDS`.

```powershell
docker compose up --build -d --wait
docker compose ps
curl.exe http://127.0.0.1:8080/health
```

При первом старте Speech Service загружает модель `base` в отдельный Docker volume. Размер модели и число параллельных транскрибаций задаются через `WHISPER_MODEL` и `WHISPER_PARALLELISM`. Для остановки используйте `docker compose down`.

`POST /api/v1/notes/{noteId}/prepare` возвращает `202 Accepted` и ссылку на конспект в `Location`. Опросите её до `READY`, `INSUFFICIENT` или `ANALYSIS_FAILED`. Последние два состояния допускают повторный запрос подготовки.

Для голосового ответа отправьте аудиофайл в теле `POST /api/v1/notes/{noteId}/reviews/{sessionId}/answers/audio?answerId={uuid}` с Bearer-токеном и заголовком `Content-Type: audio/wav` (или соответствующим `audio/*`). Для уточняющего вопроса добавьте `questionId` в query. Предел файла — 20 МиБ.

## Проверки

```powershell
.\gradlew.bat build ktlintCheck
docker compose config --quiet
```

На Linux и macOS используйте `./gradlew`. Для Gradle нужен JDK 21, для сквозных тестов PostgreSQL и Kafka — запущенный Docker. Тесты обращаются к локальному HTTP-стенду вместо внешнего LLM API. Тест Python запускается с `grpcio-tools` и зависимостями из `speech-service/requirements.txt` и использует модель-двойник.

```powershell
python -m grpc_tools.protoc -I grpc-contracts/src/main/proto --python_out=speech-service --grpc_python_out=speech-service grpc-contracts/src/main/proto/speech.proto
python -m unittest discover -s speech-service
```

[Архитектура ЛР2–3](docs/architecture.md) · [Бизнес-сценарий и REST API ЛР1](docs/LAB1.md)

### Голосовые ответы и напоминания

При свободном пересказе и уточняющем вопросе оставьте текстовое поле пустым. Нажмите «Записать голос», разрешите использование микрофона и завершите запись. Можно выбрать готовый аудиофайл до 20 МиБ. Для записи клиент формирует WAV 16 кГц, моно, 16 бит, до 10 минут. На Desktop нужен доступ JVM к устройству записи.

Кнопка «Отправить на распознавание» передаёт байты с MIME-типом audio/* и идентификаторами ответа и вопроса. API вызывает Python Speech Service по gRPC, затем автоматически анализирует транскрипцию. В обычном compose.demo.yaml распознавание выполняет локальный Faster Whisper, ответы оценщика заданы примерами ЛР3. Для демонстрации используйте английские фразы из USE_CASES.md. При ошибке распознавания запись доступна для повторной отправки. После успеха клиент освобождает ссылку на аудио. Исходный файл пользователя остаётся на устройстве.

В списке конспектов переключатель управляет напоминаниями внутри приложения для текущего сеанса. Вход и обновление списка загружают /schedules/due. Нажатие на напоминание открывает соответствующий конспект. На экране расписания доступны даты повторений. При выходе из приложения фоновые уведомления не отправляются.
