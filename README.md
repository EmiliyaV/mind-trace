# Mind Trace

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
