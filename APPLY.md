# Explore With Me · этап 3, шаг 9

Патч рассчитан на ветку `recommendations` после применения файлов из шагов 1–8. Скопируй `stage-3-final.patch` в корень проекта, рядом с `pom.xml`. Если есть свои незакоммиченные правки, сначала зафиксируй их, чтобы видеть изменения этого шага отдельно.

```bash
git apply --check stage-3-final.patch
git apply stage-3-final.patch
git status --short
```

Первая команда проверяет совместимость. Если она сообщает, что патч не применяется, сравни затронутые файлы с текущей веткой перед второй командой. Если проверка прошла, оставь сам файл патча за пределами коммита.

## Что меняется

| Путь от корня проекта | Изменение |
| --- | --- |
| `statistics-service` | Удаляются старые REST-модули и клиент. Появляются Dockerfile для Collector, Aggregator и Analyzer |
| `common` и `core/main-service` | Удаляются старые Feign-зависимости. Ответы комментариев заполняют объект `author` |
| `docker-compose.yml`, `infra/config-repo` | Старый сервис статистики заменяется тремя сервисами рекомендаций. Gateway больше не маршрутизирует `/hit` и `/stats` |
| `ewm-main-service-spec.json`, `postman`, `README.md` | Обновлены внешний контракт, коллекции и документация. Старая коллекция статистики сохранена в `postman/legacy-stage-2` |

## Проверка после применения

```bash
mvn clean verify
docker compose config --quiet
docker compose up -d --build --remove-orphans
docker compose ps -a
```

В Postman импортируй `postman/ewm-main-service.json`, `postman/feature.json` и `postman/recommendations.json`. Запусти каждую коллекцию через `http://localhost:8080`. Для рекомендаций используй Collection Runner, чтобы подготовительные запросы сохранили ID пользователей, категории и событий.

Для сдачи создай PR из `recommendations` в `main` и проверь в GitHub Actions режимы `COLLECTION`, `AGGREGATION` и `ANALYZE`.
