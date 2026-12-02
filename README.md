# Explore With Me

Explore With Me — сервис для поиска мероприятий и организации совместного досуга. Пользователи могут создавать мероприятия, искать опубликованные события, подавать заявки на участие и оставлять комментарии. Администраторы управляют пользователями, категориями и подборками, модерируют события и комментарии.

Основной API разделён на четыре микросервиса. На третьем этапе к ним добавлена система рекомендаций, которая учитывает просмотры, заявки на участие и лайки. Публичный API доступен через Gateway по адресу `http://localhost:8080`.

## Архитектура

| Сервис | Ответственность | База в Docker Compose |
| --- | --- | --- |
| [`event-service`](core/main-service/event-service) | События, категории и подборки | `ewm-event` |
| [`request-service`](core/main-service/request-service) | Заявки на участие, подтверждение и отклонение | `ewm-request` |
| [`user-service`](core/main-service/user-service) | Администрирование пользователей и предоставление данных о них | `ewm-user` |
| [`comment-service`](core/main-service/comment-service) | Создание, чтение, редактирование и модерация комментариев | `ewm-comment` |
| [`collector`](statistics-service/collector) | Принимает действия пользователей по gRPC и публикует их в Kafka | — |
| [`aggregator`](statistics-service/aggregator) | Читает действия, пересчитывает сходство событий и публикует его в Kafka | — |
| [`analyzer`](statistics-service/analyzer) | Сохраняет действия и сходства, считает рейтинги и выдаёт рекомендации по gRPC | `ewm_analyzer` |

[`main-service`](core/main-service/pom.xml) объединяет четыре прикладных сервиса при сборке Maven. В [`common`](common) находятся общие DTO, исключения и Feign-клиенты. Для каждого сервиса с постоянным хранилищем выделена отдельная база PostgreSQL. Межсервисные ссылки, например `initiator_id` и `author_id`, хранятся как идентификаторы.

- [`discovery-server`](infra/discovery-server) ведёт реестр Eureka. Панель реестра открывается на `http://localhost:8761`.
- [`config-server`](infra/config-server) загружает настройки из [`infra/config-repo`](infra/config-repo) в режиме `native`. Общие параметры находятся в [`application.yml`](infra/config-repo/application.yml), конфигурации прикладных сервисов — в [`core`](infra/config-repo/core), статистики — в [`statistics-service`](infra/config-repo/statistics-service).
- [`gateway-server`](infra/gateway-server) направляет клиентские запросы в нужный сервис по его имени в Eureka. Правила маршрутизации описаны в [`gateway-server.yml`](infra/config-repo/infra/gateway-server.yml). Параметры для запуска в контейнерах задаются в [`docker-compose.yml`](docker-compose.yml).

Стек проекта включает Java 21, Spring Boot 3.5, Spring Cloud 2025.0, OpenFeign, gRPC, Protobuf, Avro, Kafka, PostgreSQL и Maven.

## Внутренний API

Сервисы обращаются друг к другу через OpenFeign по именам из Eureka. Контракты клиентов находятся в [`common/openfeign`](common/src/main/java/ru/yandex/practicum/common/openfeign).

| Сервис | Запрос | Назначение |
| --- | --- | --- |
| `event-service` | `GET /internal/events/{id}` | Возвращает `EventFullDto`. Сервисы заявок и комментариев используют статус события, а сервис заявок также использует ID организатора и параметры участия. Запрос не регистрирует просмотр. |
| `event-service` | `GET /internal/events/{id}/exists` | Проверяет, существует ли событие. Используется сервисом комментариев. |
| `event-service` | `GET /internal/events/exists/category/{id}` | Проверяет, есть ли события в категории перед её удалением. |
| `event-service` | `GET /internal/events/initiator/{id}` | Проверяет, организовал ли пользователь какие-либо события. Используется при удалении пользователя. |
| `user-service` | `GET /internal/users/{id}` | Возвращает `UserDto` для сервисов событий и комментариев. |
| `user-service` | `POST /internal/users/batch` | Возвращает пользователей по списку ID. Используется для организаторов событий и авторов комментариев. |
| `user-service` | `GET /internal/users/{id}/exists` | Проверяет, существует ли пользователь. Используется сервисом комментариев. |
| `request-service` | `GET /internal/requests/event/{eventId}/confirmed-count` | Возвращает число подтверждённых заявок для одного события. |
| `request-service` | `GET /internal/requests/events?ids=10&ids=20` | Возвращает числа подтверждённых заявок по переданным ID событий. |

Пакетный эндпоинт возвращает JSON-объект вида `{"10": 3}`. Событие `10` имеет три заявки со статусом `CONFIRMED`. Если в успешном ответе ключ `20` отсутствует, у этого события ноль подтверждённых заявок.

## Рекомендации и рейтинг

- `event-service` отправляет `VIEW` при открытии публичной карточки и `LIKE` после проверки факта просмотра. `request-service` отправляет `REGISTER` после успешного коммита заявки.
- Collector публикует действия в `stats.user-actions.v1`. Aggregator читает этот топик, рассчитывает косинусное сходство и публикует обновления в `stats.events-similarity.v1`. Analyzer читает оба топика и хранит результаты в PostgreSQL.
- Для пары пользователь–событие учитывается максимальный вес действия. Просмотр даёт `0.4`, заявка — `0.8`, лайк — `1.0`. Рейтинг события равен сумме этих весов по пользователям. Списки запрашивают рейтинги пачкой. При сортировке `RATING` рейтинг применяется до пагинации.
- Рекомендации исключают события, с которыми пользователь уже взаимодействовал. Публичный API возвращает только опубликованные события. Поле `rating` в этих ответах содержит общий рейтинг события.

| gRPC-сервис | RPC | Контракт и назначение |
| --- | --- | --- |
| `stats.service.collector.UserActionController` | `CollectUserAction` | [user_action.proto](statistics-service/serialization/proto-schemas/src/main/proto/user_action.proto) · Регистрация действия |
| `stats.service.dashboard.RecommendationsController` | `GetRecommendationsForUser`, `GetSimilarEvents`, `GetInteractionsCount` | [recommendations.proto](statistics-service/serialization/proto-schemas/src/main/proto/recommendations.proto) · Рекомендации, похожие события и пакетное чтение рейтингов |

Avro-схемы находятся в [`avro-schemas`](statistics-service/serialization/avro-schemas/src/main/avro). Адрес Kafka внутри Compose — `kafka:29092`, с хоста — `localhost:9092`. Compose создаёт оба топика с одной партицией. Клиенты gRPC получают адреса Collector и Analyzer через Eureka.

## Запуск

Понадобятся JDK 21, Maven и Docker Compose. Выполни команды из корня репозитория. Dockerfile берут JAR-файлы из `target`, поэтому сначала собери Maven-проект.

```bash
mvn clean verify
docker compose up -d --build --remove-orphans
docker compose ps
curl -i http://localhost:8080/categories
```

Проверь регистрацию сервисов в Eureka на `http://localhost:8761`. Контейнер `kafka-init-topics` должен завершиться с кодом 0. Остановить окружение можно командой `docker compose down`.

### Запуск из JAR

Подними базы данных и Kafka, затем запусти приложения из корня репозитория в отдельных терминалах. Сначала запусти Discovery Server, дождись доступности порта `8761`, затем запусти Config Server и дождись его регистрации в Eureka.

```bash
docker compose up -d ewm-event ewm-request ewm-user ewm-comment analyzer-db kafka-init-topics

java -jar infra/discovery-server/target/discovery-server-0.0.1-SNAPSHOT.jar
java -jar infra/config-server/target/config-server-0.0.1-SNAPSHOT.jar
```

Прикладные сервисы получают адреса баз через аргументы запуска. Analyzer использует конфигурацию PostgreSQL из Config Server с портом `5438`.

```bash
java -jar statistics-service/collector/target/collector-0.0.1-SNAPSHOT.jar
java -jar statistics-service/aggregator/target/aggregator-0.0.1-SNAPSHOT.jar
java -jar statistics-service/analyzer/target/analyzer-0.0.1-SNAPSHOT.jar
java -jar core/main-service/user-service/target/user-service-0.0.1-SNAPSHOT.jar --spring.datasource.url=jdbc:postgresql://localhost:5436/ewm-user
java -jar core/main-service/event-service/target/event-service-0.0.1-SNAPSHOT.jar --spring.datasource.url=jdbc:postgresql://localhost:5434/ewm-event
java -jar core/main-service/request-service/target/request-service-0.0.1-SNAPSHOT.jar --spring.datasource.url=jdbc:postgresql://localhost:5435/ewm-request
java -jar core/main-service/comment-service/target/comment-service-0.0.1-SNAPSHOT.jar --spring.datasource.url=jdbc:postgresql://localhost:5437/ewm-comment
java -jar infra/gateway-server/target/gateway-server-0.0.1-SNAPSHOT.jar
```

## Публичный API и тесты

[OpenAPI основного сервиса](ewm-main-service-spec.json) описывает API событий, заявок, пользователей, категорий, подборок и рекомендаций. Маршруты `GET /events/{id}`, `GET /events/recommendations` и `PUT /events/{eventId}/like` требуют положительный `X-EWM-USER-ID`. Обычный `GET /events` заголовок не требует и просмотры не создаёт.

| Коллекция | Что проверяет |
| --- | --- |
| [Основной API](postman/ewm-main-service.json) | Работа основного API через Gateway и поле `rating` в ответах |
| [Комментарии](postman/feature.json) | Создание, чтение, редактирование и модерация |
| [Рекомендации](postman/recommendations.json) | Просмотры, заявки, лайки, расчёт рейтинга, порядок сортировки и исключение событий из рекомендаций |

Импортируй коллекции и запускай их целиком. По умолчанию `baseUrl` равен `http://localhost:8080`. Коллекция рекомендаций создаёт собственные данные и опрашивает Gateway, пока Kafka-обработчики не пересчитают результаты. [Архив статистики этапа 2](postman/legacy-stage-2) сохранён для истории. Маршруты `/hit` и `/stats` сняты с Gateway.

При сбое Analyzer публичная карточка и обычный список возвращают `rating: 0.0`. При недоступности Collector карточка по-прежнему отдаётся, а сервер пишет предупреждение о просмотре в лог. При сбое сервиса заявок публичные ответы используют `confirmedRequests: 0`, а фильтр `onlyAvailable=true` оставляет события без лимита.

Для PR из `recommendations` в `main` проверь три режима [учебного workflow](.github/workflows/api-tests.yml) в GitHub Actions — `COLLECTION`, `AGGREGATION` и `ANALYZE`.