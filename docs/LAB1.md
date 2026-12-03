# Mind Trace — лабораторная работа №1

## Что реализовано

Модульный монолит на Kotlin/JVM 21 и Ktor: пользователи, версионируемые текстовые конспекты, подготовка blueprint, повторение с оцениванием и уточняющими вопросами, история и интервальное расписание. Внешний REST API работает с PostgreSQL. Основной сценарий использует реальный адаптер OpenAI-compatible Chat Completions, если задан endpoint, модель и ключ. Без них сервер и операции хранения запускаются, но подготовка/анализ возвращают 502, а не подставляют фиктивный успех. Голосовые ответы и уведомления не входят в реализованный сценарий ЛР1.

## Быстрый запуск

Требуются Docker Desktop/Engine с Compose v2. Для запуска тестов из IDE или Gradle Wrapper нужен JDK 21.

При первом применении патча создаётся локальный .env с случайными DB_PASSWORD и JWT_SECRET, если его не было. Он исключён из Git и Docker build context.

Если .env отсутствует, скопируйте .env.example в .env, задайте DB_PASSWORD и JWT_SECRET (не менее 32 байт для JWT; для локальной разработки сгенерируйте значения командой python -c "import secrets; print(secrets.token_hex(32))" дважды).

```powershell
docker compose up --build -d
docker compose ps
docker compose logs -f app
```

Сервер: http://127.0.0.1:8080. Проверка: `curl.exe http://127.0.0.1:8080/health`. PostgreSQL с хоста доступен по порту 5433, из контейнера app — по db:5432. Flyway применяет V1 и V2 до запуска HTTP-сервера. Ошибка миграции останавливает запуск. После изменения схемы создавайте новый V3 и т. д., не редактируйте уже применённые миграции.

```powershell
docker compose down
docker compose up -d
```

Данные в именованном томе сохраняются. Команда `docker compose down -v` удаляет том вместе со всеми данными — только для осознанного сброса. Изменение DB_PASSWORD в .env не меняет пароль уже инициализированного PostgreSQL.

## Подключение LLM

В .env необходимо заполнить LLM_ENDPOINT (полный HTTPS URL метода Chat Completions), LLM_MODEL (идентификатор модели провайдера) и LLM_API_KEY. Адаптер отправляет Bearer-токен и messages, читает choices[0].message.content и разбирает JSON соответствующей операции. Точные адрес и модель Luna нужно проверить в документации конкретного провайдера; в патче не заложено предположение о них. Не коммитьте ключ.

```powershell
docker compose up -d --force-recreate app
```

Для вызовов LLM есть таймаут, а автоматических повторов внешнего запроса нет; приложение использует сохранённое состояние и /resume или /prepare. Не запускайте публично без HTTPS/reverse proxy, ограничения размера HTTP-запросов и rate limiting; compose по умолчанию слушает loopback.

## REST API

Все пути ниже имеют префикс /api/v1, кроме /health. Для защищённых запросов требуется Authorization: Bearer <accessToken>. UUID владельца берётся исключительно из проверенного токена, не из тела запроса.

| Метод | Путь | Результат |
|---|---|---|
| GET | /health (без префикса) | Состояние PostgreSQL |
| POST | /auth/register | 201, пользователь |
| POST | /auth/login | 200, accessToken |
| GET | /me | Пользователь |
| PUT | /me/time-zone | Изменение часового пояса |
| GET, POST | /notes | Список, создание (201) |
| GET, PUT, DELETE | /notes/{noteId} | Чтение, новая версия, удаление (204) |
| POST | /notes/{noteId}/prepare | Подготовка blueprint |
| GET | /notes/{noteId}/versions | Версии |
| GET | /notes/{noteId}/versions/{versionId} | Конкретная версия |
| GET | /notes/{noteId}/blueprint?versionId=... | Blueprint текущей или исторической версии |
| GET, POST | /notes/{noteId}/reviews | История, начало/возобновление существующей сессии (200/201) |
| GET | /notes/{noteId}/reviews/{sessionId} | Состояние сессии |
| POST | /notes/{noteId}/reviews/{sessionId}/answers | Ответ и продвижение сценария |
| POST | /notes/{noteId}/reviews/{sessionId}/resume | Возобновление/повтор после ошибки |
| POST | /notes/{noteId}/reviews/{sessionId}/advance | Продолжение ожидающей LLM-операции |
| POST | /notes/{noteId}/reviews/{sessionId}/interrupt | Пауза |
| POST | /notes/{noteId}/reviews/{sessionId}/stop | Остановка |
| POST | /notes/{noteId}/reviews/{sessionId}/preliminary | Необязательная предварительная оценка |
| GET | /notes/{noteId}/schedule | Расписание |
| GET | /notes/{noteId}/schedule/history | Выполненные повторения |
| GET | /schedules | Расписания пользователя |
| GET | /schedules/due | Просроченные/сегодня |
| GET | /schedules/planned?from=2026-01-01&through=2026-12-31 | План за период |

Ошибки: 400 (входные данные), 401 (токен/учётные данные), 404 (несуществующий или чужой ресурс), 409 (бизнес-конфликт), 502 (внешний LLM), 500 (непредвиденная ошибка), 503 (DB health). Ошибки содержат code и message.

### Демонстрация вручную в PowerShell

```powershell
$base = "http://127.0.0.1:8080/api/v1"
$identity = @{ email = "demo@example.com"; password = "local-demo-password-123"; timeZone = "Europe/Moscow" } | ConvertTo-Json
Invoke-RestMethod "$base/auth/register" -Method Post -ContentType "application/json" -Body $identity
$login = Invoke-RestMethod "$base/auth/login" -Method Post -ContentType "application/json" -Body $identity
$headers = @{ Authorization = "Bearer $($login.accessToken)" }
$note = Invoke-RestMethod "$base/notes" -Method Post -Headers $headers -ContentType "application/json" -Body (@{title="Kafka offsets";content="An offset is the position of a record in a partition."} | ConvertTo-Json)
$root = "$base/notes/$($note.id)"
Invoke-RestMethod "$root/prepare" -Method Post -Headers $headers
$session = Invoke-RestMethod "$root/reviews" -Method Post -Headers $headers
$review = "$root/reviews/$($session.id)"
$answer = @{answerId=[guid]::NewGuid().ToString();text="An offset is a position.";questionId=$null} | ConvertTo-Json
$session = Invoke-RestMethod "$review/answers" -Method Post -Headers $headers -ContentType "application/json" -Body $answer
$session
```

Если поле pendingQuestion не null, ответьте на его text с новым answerId и questionId = pendingQuestion.id. Итоговый балл находится в result, когда status = COMPLETED. Для безопасного повторения того же запроса после ошибки используйте прежний answerId и тот же текст. Если статус FAILED, вызовите /resume. Для проверки истории и расписания:

```powershell
Invoke-RestMethod "$root/reviews" -Headers $headers
Invoke-RestMethod "$root/schedule" -Headers $headers
Invoke-RestMethod "$root/versions" -Headers $headers
```

Регистрация повторно того же email вернёт 409; после первого запуска просто авторизуйтесь. Все значения пароля в примерах — только локальные демонстрационные данные.

## Тесты

```powershell
.\gradlew.bat test
.\gradlew.bat :app:test --tests "*LlmAdapterContractTest"
.\gradlew.bat :app:test --tests "*HttpWorkflowTest"
```

Linux/macOS: ./gradlew вместо .\gradlew.bat. Отчёт app/build/reports/tests/test/index.html.

LlmAdapterContractTest запускает настоящий HTTP-клиент против локального HTTP-сервера с подготовленными запросами/ответами из app/src/test/resources/fixtures. Реальный ключ не нужен.

HttpWorkflowTest использует Ktor testApplication, настоящий PostgreSQL 16 через Testcontainers, Flyway и настоящие JDBC-репозитории, подменяя только внешний LLM. Проверяет регистрацию, авторизацию, валидацию, недоступность чужих данных, создание конспекта, подготовку, восстановление после ошибки 503 LLM, уточняющий вопрос, итоговую оценку, повтор запроса с тем же answerId, расписание, новую версию, восстановление данных через новый composition root, удаление и откат при нарушении deferred FK. Для теста нужен запущенный Docker; если Docker недоступен, Testcontainers помечает тесты как skipped — это не доказательство прохождения сценария. Убедитесь по отчёту, что HttpWorkflowTest действительно выполнен.

## Архитектурные решения

- notes, assessment, scheduling, users содержат Domain и порты Application. app координирует межмодульные UseCase, содержит JDBC/HTTP/security адаптеры, REST presentation и composition root (AppComponents). Domain не зависит от Ktor, Jackson, PostgreSQL, Flyway, HikariCP или Auth0.
- JdbcTransactionRunner выдаёт одно JDBC Connection на весь синхронный transaction block. Dispatchers.IO — выполнение блокирующего JDBC вне вычислительного диспетчера. ThreadLocal допустим именно потому, что block не suspend. commit/rollback и снятие привязки в finally. NoteRepository.lockById реализован SELECT FOR UPDATE; use case получает блокировку перед изменениями конспекта/сессии. Внешние вызовы происходят вне транзакции.
- V1: users, user_credentials, notes, note_versions, assessment_blueprints. Версии неизменяемы, один blueprint на конкретную версию, текущие ссылки notes защищены составными deferred FK. INSERT notes может предшествовать INSERT note_versions, потому что проверка выполняется при COMMIT.
- V2: repetition_schedules, repetitions, review_sessions. Не более одной открытой сессии на note, одного расписания на note и одной запланированной даты на расписание. Завершение сессии и изменение расписания атомарны. Циклические FK между review_sessions и repetitions проверяются при COMMIT; это также позволяет удалить агрегаты в порядке существующего NoteUseCases.delete.
- JSONB используется для неизменяемого дерева blueprint, политики расписания и полного внутреннего состояния ReviewSession (политика, вопросы, ответы, прогресс, доказательства, результат, lease). Заголовки агрегатов и внешние связи остаются реляционными. Это сознательный компромисс для ЛР1: проще восстановить агрегат целиком, но SQL-аналитика по элементам JSONB и ограничения на вложенные данные сложнее. Вложенные инварианты проверяет доменный restore; при изменении Java/Kotlin формата потребуется миграция JSON. Не хранится сериализация классов JVM или произвольный Java ObjectStream.
- Пароли хешируются PBKDF2-HMAC-SHA256 с индивидуальной случайной солью; токены подписаны HS256, срок 12 часов. Секреты из окружения. Нет refresh-токенов, восстановления пароля, блокировки попыток и production rate limiting.
- Зависимости библиотек в gradle/libs.versions.toml, подключение только в app/build.gradle.kts. Образы собираются через multi-stage Dockerfile.
- До ЛР2–3 нет Kafka/Outbox, отдельного STT-адаптера и фоновых задач. Нет REST endpoint для аудио. Нужен отдельный этап для их подключения.
