# Mind Trace

## ЛР1: запуск серверной части Mind Trace

Модульный монолит Kotlin + Ktor + PostgreSQL + Flyway. Сценарий: регистрация, создание конспекта, подготовка LLM, текстовое повторение, оценка и расписание.

1. Установите Docker с Compose v2. Патч создаёт локальный .env, если он отсутствует; иначе настройте его по .env.example.
2. Запустите `docker compose up --build -d`; сервер доступен на http://127.0.0.1:8080, проверка — `GET /health`.
3. Для настоящего LLM заполните LLM_ENDPOINT, LLM_MODEL, LLM_API_KEY в .env и выполните `docker compose up -d --force-recreate app`.
4. Тесты (JDK 21, для интеграционных тестов Docker): `./gradlew test` или `.\gradlew.bat test`.
5. Для остановки: `docker compose down`. Данные сохраняются в томе PostgreSQL.

[Подробные инструкции, REST API, демонстрационный сценарий, миграции и тесты](docs/LAB1.md).
