# Vehicle Request System

## Product

Мы делаем систему заявок на служебные машины. Люди отслеживают заявку на машину (vehicle request).

Сотрудник создаёт заявку, руководитель согласует, диспетчер назначает машину.

## Core item

Заявка на машину — `VehicleRequest`.

- `VehicleRequestId` — UUID, колонка `id`
- номер для человека `VR-1042` — колонка `business_key`
- `VehicleRequestStatus` — статусы ниже
- `VehicleRequestPolicy` — какие переходы разрешены

Статусы: `DRAFT` → `SUBMITTED` → `APPROVED` → `ASSIGNED` → `COMPLETED`, из `SUBMITTED` можно в `REJECTED`.

## Status table

| Из | В | Результат |
| --- | --- | --- |
| `DRAFT` | `SUBMITTED` | разрешено |
| `SUBMITTED` | `APPROVED` | разрешено |
| `DRAFT` | `APPROVED` | запрещено |
| `COMPLETED` | `DRAFT` | запрещено |

Эти четыре строки проверяются в `VehicleRequestPolicyTest` через `@CsvSource`.

## Forbidden — why

- `DRAFT` → `APPROVED`: нельзя пропустить отправку на согласование, руководитель не видел заявку.
- `COMPLETED` → `DRAFT`: поездка уже была, машину вернули. Нужно создать новую заявку.

## Rules (Lab 2)

Интерфейс `Rule`, две реализации:

- `TransitionRule` — проверяет таблицу переходов через `VehicleRequestPolicy`
- `ClosedRequestRule` — из `COMPLETED` и `REJECTED` никуда нельзя

Они соединяются в `RuleConfig` (`@Bean`), `VehicleRequestService` получает `Rule` через конструктор.

## Packages

```
  dto            client                 handler          config
  (JSON later)   HttpNotificationClient Controller       Application, RuleConfig
                 DownstreamClientConfig ApiErrorHandler  SecurityConfig, UsersConfig
                 DownstreamProperties   CorrelationFilter
                                                      VehicleRequestService (@Transactional)
       \              \                  /                  |               \
        \              \                /              injects Rule      persistence
                          domain                                         VehicleRequestEntity (@Entity)
     VehicleRequestId  VehicleRequestStatus  VehicleRequestPolicy        VehicleRequestJpa (EntityManager)
     Rule  TransitionRule  ClosedRequestRule
     NotificationPort  DuplicateVehicleRequest
     DownstreamUnavailable  DownstreamRejected
              (no Spring, no JPA)
```

## Database (Lab 3)

Таблица создаётся миграцией Flyway `src/main/resources/db/migration/V1__create_vehicle_request.sql`.
Hibernate таблицы не создаёт, только проверяет (`ddl-auto: validate`).

- `id uuid PRIMARY KEY` — суррогатный ключ
- `business_key text NOT NULL UNIQUE` — номер заявки
- `status text NOT NULL` + `CHECK` с теми же шестью статусами
- `purpose text NOT NULL` — цель поездки
- `created_at timestamptz DEFAULT now()`

Тесты (`VehicleRequestJpaTest`):

- `secondStatementRollsBack` — `insertTwice`, одна транзакция, второй insert падает → откат, count = **0**
- `secondRequestKeepsTheFirst` — второй `register` с тем же номером → `DuplicateVehicleRequest`, первая заявка остаётся, count = **1**

`DuplicateVehicleRequest` — unchecked, лежит в `domain`. Ловим `DataIntegrityViolationException` после `flush()` в сервисе.

Откат руками в psql: `docs/rollback-demo.sql`.

## REST API (Lab 4)

| Запрос | Ответ |
| --- | --- |
| `POST /api/v1/vehicle-requests` `{"businessKey":"VR-1042","purpose":"Поездка в аэропорт"}` | **201**, `Location: .../api/v1/vehicle-requests/{uuid}`, статус `DRAFT` |
| `GET /api/v1/vehicle-requests/{uuid}` | **200**, заявка |
| пустой `purpose` / `businessKey`, `purpose` > 120 | **400** `VALIDATION`, в тексте имя поля |
| `GET /api/v1/vehicle-requests/VR-1042` (номер вместо UUID) | **400** `VALIDATION`, `id must be a UUID` |
| UUID нормальный, но заявки нет | **404** `NOT_FOUND` |
| тот же `businessKey` второй раз | **409** `DUPLICATE`, в базе так и остаётся 1 строка |

`purpose` — это поле `title` из задания (цель поездки, до 120 символов).

Любая ошибка — только `{"code","message","correlationId"}`. Если клиент прислал `X-Correlation-Id`, он возвращается в ответе.

Кто за что отвечает:

- `domain` — `VehicleRequest`, `VehicleRequestNotFound`, `DuplicateVehicleRequest`. Без Spring и без `jakarta.validation`.
- `handler` — `VehicleRequestController` (выбирает 201), `CreateVehicleRequest` (`@NotBlank`, `@Size`), `VehicleRequestResponse`, `ApiError`, `ApiErrorHandler` (исключение → 400/404/409/415/500).
- `persistence` — `VehicleRequestEntity`, в JSON никогда не попадает.

Swagger: `http://localhost:8080/swagger-ui.html`, спецификация `/v3/api-docs`.

## Config (Lab 4, неделя 10)

- `application.yaml` — общее: `ddl-auto: validate`, Flyway, стектрейсы выключены, наружу только `health` и `info`. Паролей нет.
- `application-dev.yaml` — localhost `css`/`css`, `app.downstream.base-url` = порт 9090, `timeout: 2s`, хеши учебных пользователей. Включается по умолчанию.
- `application-prod.yaml` — `CSS_DB_URL`, `CSS_DB_USER`, `CSS_DB_PASSWORD`, `CSS_JWT_SECRET`, `APP_DOWNSTREAM_BASEURL`, `CSS_EMPLOYEE_LOGIN`, `CSS_EMPLOYEE_HASH`, `CSS_MANAGER_LOGIN`, `CSS_MANAGER_HASH` из окружения, запуск с `SPRING_PROFILES_ACTIVE=prod`. Значений по умолчанию нет: без переменной приложение не стартует.
- `DownstreamProperties` (`@ConfigurationProperties("app.downstream")`) — адрес сервиса диспетчера и timeout.

В Java-коде нет ни паролей, ни секретов, ни адресов: всё читается из yaml или переменных окружения.

`GET /actuator/health` → 200 `UP`, `GET /actuator/info` → 200. `/actuator/env`, `/actuator/metrics`, `/actuator/heapdump` → **404**: они не выставлены наружу (`exposure.include: health,info`).

Тесты:

- `VehicleRequestControllerTest` (`@WebMvcTest`, сервис замокан, без базы) — 201, 400, 404, 409, UUID в пути, `X-Correlation-Id`.
- `PlatformTest` (`@SpringBootTest`, профиль `dev`) — значения из yaml, health 200, env 404, второй POST → 409 и count = 1.

## Security (Lab 5)

Две роли:

- `EMPLOYEE` - сотрудник: создаёт, читает и отправляет заявку на согласование
- `MANAGER` - руководитель: всё то же + **согласует** заявку (закрытое действие)

### Rules table

| Action | EMPLOYEE | MANAGER | No token |
| --- | --- | --- | --- |
| `POST /api/v1/auth/login` | anyone | anyone | allowed |
| Create and read: `POST /api/v1/vehicle-requests`, `GET /api/v1/vehicle-requests/{id}` | yes | yes | 401 |
| Submit: `POST /api/v1/vehicle-requests/{id}/submit` (DRAFT -> SUBMITTED) | yes | yes | 401 |
| **Approve: `POST /api/v1/vehicle-requests/{id}/approve` (SUBMITTED -> APPROVED)** | **403** | yes | 401 |
| `GET /api/me` | yes | yes | 401 |
| `GET /actuator/health` | anyone | anyone | allowed |
| Auth page `/`, `/index.html`, `/style.css`, `/app.js` | anyone | anyone | allowed |
| Swagger `/swagger-ui.html`, `/swagger-ui/**`, `/v3/api-docs/**` | anyone | anyone | allowed |
| `GET /actuator/info` | anyone | anyone | allowed |
| Other actuator (`env`, `metrics`, `heapdump`) | 404 | 404 | 404 |
| Anything else | 403 | 403 | 401 |

Правила в `SecurityConfig` идут в том же порядке. Approve стоит **выше** `/api/v1/**`, иначе сотрудник получил бы 200.
На методе `approve` в сервисе ещё стоит `@PreAuthorize("hasRole('MANAGER')")` - второй замок.

### Login and token

- `POST /api/v1/auth/login` `{"username":"employee","password":"employee-dev"}` -> `200` `{"accessToken":"eyJ...","tokenType":"Bearer","expiresIn":900}`
- Токен HS256, `iss` = `vehicle-request-system`, живёт 15 минут (`app.jwt.issuer` и `app.jwt.lifetime` в `application.yaml`), в claim `roles` роль без `ROLE_` (`["EMPLOYEE"]`)
- Дальше каждый запрос с заголовком `Authorization: Bearer <token>`
- Неизвестный пользователь и неверный пароль - одинаково: `401 UNAUTHENTICATED`, `bad username or password`

### Users table (Flyway V2)

Пользователи хранятся в PostgreSQL, таблица `users` (`V2__create_users.sql`):

- `username text PRIMARY KEY`
- `password_hash text NOT NULL` — только BCrypt-хеш `{bcrypt}$2a$10$...`, самого пароля нет нигде
- `role text NOT NULL` + `CHECK (role IN ('EMPLOYEE', 'MANAGER'))`

Имена и хеши в SQL не записаны: Flyway подставляет их из настроек (`spring.flyway.placeholders`).
В `dev` они в `application-dev.yaml`, в `prod` — в переменных `CSS_EMPLOYEE_LOGIN`, `CSS_EMPLOYEE_HASH`, `CSS_MANAGER_LOGIN`, `CSS_MANAGER_HASH`.
Логин читает таблицу через `JdbcUserDetailsManager` (`UsersConfig`). Таблицу добавили по требованию преподавателя.

Учебные пользователи (`dev`):

| Username | Password | Role |
| --- | --- | --- |
| `employee` | `employee-dev` | EMPLOYEE |
| `manager` | `manager-dev` | MANAGER |

### Errors

| Situation | Status | code | message |
| --- | --- | --- | --- |
| Нет токена / токен испорчен / чужая подпись / истёк / чужой `iss` | 401 | `UNAUTHENTICATED` | `valid token required` |
| Неверный логин или пароль | 401 | `UNAUTHENTICATED` | `bad username or password` |
| Роль не подходит (EMPLOYEE на approve) | 403 | `FORBIDDEN` | `not allowed for your role` |
| Правило статусов запрещает переход (approve у DRAFT) | 409 | `TRANSITION_NOT_ALLOWED` | `cannot move from DRAFT to APPROVED` |

Тело как в Lab 4: `code`, `message`, `correlationId`.

### Secret

- `application-dev.yaml`: `app.jwt.secret` - учебное значение, 42 символа
- `application-prod.yaml`: `app.jwt.secret: ${CSS_JWT_SECRET}`, значения по умолчанию нет
- `application.yaml`: секрета нет. Секрет короче 32 символов - приложение не стартует

### Auth page

`http://localhost:8080/` - наша страница (`src/main/resources/static/`), не форма Spring.
Вход, имя и роль из `/api/me`, создать / прочитать / отправить заявку, approve (EMPLOYEE -> 403, MANAGER -> APPROVED), выход.
Токен хранится только в переменной JavaScript.

## Downstream (Lab 6)

После согласования заявки мы сообщаем сервису диспетчера, что машину можно назначать:
`POST {app.downstream.base-url}/notifications` с телом `{"requestId":"<uuid>","from":"SUBMITTED","to":"APPROVED"}`.

**Это побочное действие после commit, а не обязательная проверка.** Согласование решает руководитель,
диспетчер только узнаёт о нём. Поэтому **timeout согласование не отменяет: заявка остаётся `APPROVED`, клиент получает 200**.

| | Наш выбор: side effect after commit |
| --- | --- |
| Когда | после того как строка `APPROVED` закоммичена |
| Timeout или 5xx / 429 | **200**, строка остаётся `APPROVED` |
| 4xx от диспетчера | **200**, строка остаётся `APPROVED` |
| Что пишем в лог | `correlationId` и что диспетчер не получил уведомление (`dispatcher not notified`) |
| Второй approve | заявка уже `APPROVED` → 200, диспетчеру второй раз не пишем |

- `RestClient` строится из `DownstreamProperties`: connect timeout и read timeout = `app.downstream.timeout` (`2s` в dev).
- Timeout, отказ соединения, 429, 5xx → `DownstreamUnavailable`. Другие 4xx → `DownstreamRejected`. Оба в `domain`, без Spring.
- POST делается **один раз**, повторов нет. Чтения у соседа у нас нет — no read to retry.
- 503 `DOWNSTREAM` и 422 `DOWNSTREAM_REJECTED` к `approve` не относятся: вызов не обязательный, ответ всегда статус из Lab 5.

### Correlation id

`CorrelationFilter` стоит первым (`HIGHEST_PRECEDENCE`, раньше Spring Security) и выбирает один id на запрос:
`X-Correlation-Id` клиента, а если он пустой, длиннее 64 символов или с пробелом — новый UUID.

Один и тот же id: заголовок ответа, `correlationId` в теле 400/401/403/404/409, заголовок исходящего POST, строка лога `correlationId=...`.
Префикс продукта для ручных проверок: `vrs-`, например `vrs-4421`.

### Signals

- **Logs** — шаблон `%5p correlationId=%X{correlationId:-}`. В строках только id заявки, статусы и имя пользователя: без цели поездки, пароля и токена.
- **Metrics** — внутри приложения: `RestClient.Builder` от Spring Boot считает вызовы соседа (Micrometer). Наружу `/actuator/metrics` не открыт (404).

## Docker (Lab 6)

Образ: JRE и один jar, пользователь `app` (не root), секретов в образе нет. База — PostgreSQL на ноутбуке.

```
docker build -t vehicle-request-system:local .
```

PowerShell (хеши в одинарных кавычках, иначе PowerShell съест `$`):

```
docker run --rm -p 8080:8080 `
  -e SPRING_PROFILES_ACTIVE=prod `
  -e CSS_DB_URL=jdbc:postgresql://host.docker.internal:5432/css `
  -e CSS_DB_USER=css `
  -e CSS_DB_PASSWORD=css `
  -e CSS_JWT_SECRET=dev-only-vehicle-request-secret-0123456789 `
  -e APP_DOWNSTREAM_BASEURL=http://host.docker.internal:9090 `
  -e CSS_EMPLOYEE_LOGIN=employee `
  -e 'CSS_EMPLOYEE_HASH={bcrypt}$2a$10$x/Iq8p/J0wRZcWc.1lpvUer8ZDr1hB21zZoHSCHfi8HcljLzMFbIu' `
  -e CSS_MANAGER_LOGIN=manager `
  -e 'CSS_MANAGER_HASH={bcrypt}$2a$10$RLeVBN//CT0GKeXXVhzQbOKV4JYJHesjnJ4uS7oo/L5q7t/tnzz7u' `
  vehicle-request-system:local
```

Здесь учебные значения с ноутбука. Настоящий prod-секрет в этот файл не пишется.

Проверка (на том же ноутбуке):

```
GET http://localhost:8080/actuator/health   -> 200 {"status":"UP"}
GET http://localhost:8080/actuator/env      -> 404
GET http://localhost:8080/actuator/heapdump -> 404
```

## CI (Lab 6)

`.github/workflows/ci.yml`: на каждый push и pull request `mvn -B -ntp verify` против `postgres:16`, Temurin 21, профиль `dev`. Деплоя нет.

Зелёный запуск: _ссылка на зелёный run из вкладки Actions_

Публичного адреса нет: образ никуда не загружается.

## Tests (Lab 6)

- `HttpNotificationClientTest` — настоящий сокет (JDK `HttpServer` на `127.0.0.1`), без Spring и без базы:
  диспетчер спит 1 секунду, клиент с timeout 200ms → `DownstreamUnavailable` быстрее секунды;
  503 и 429 → `DownstreamUnavailable`, 400 → `DownstreamRejected`, во всех случаях ровно **1** POST;
  `X-Correlation-Id` из MDC уходит соседу.
- `ApproveNotificationTest` — настоящий PostgreSQL, `NotificationPort` замокан: диспетчер упал (503) или отказал (400) →
  approve возвращает `APPROVED`, в базе `APPROVED`, повторный approve диспетчера не вызывает; запрещённый approve → уведомления нет.
- `CorrelationFilterTest` (`@WebMvcTest` + `CorrelationFilter` + `SecurityConfig`) — `vrs-4421` возвращается как есть;
  без заголовка, 65 символов или с пробелом → один UUID и в заголовке, и в теле; 401 и 403 берут тот же id.
- `PlatformTest` — `info` 200, `env`, `metrics`, `heapdump` 404; в таблице `users` два пользователя и только BCrypt-хеши.

`application-dev.yaml` по-прежнему `timeout: 2s`, значение 200ms есть только в тесте.

## Freeze

После локального health 200 и зелёного Actions — только исправления ошибок до защиты. Список в `CHANGELOG.md`.

## Run

Нужен PostgreSQL на `localhost:5432`, база `css`, пользователь `css` / `css` (учебный дефолт).

```
docker run -d --name css-pg -p 5432:5432 -e POSTGRES_USER=css -e POSTGRES_PASSWORD=css -e POSTGRES_DB=css postgres:16
```

Если в базе уже есть таблица от старого JDBC-варианта, Flyway откажется запускать V1. Пересоздать базу (подключиться к `postgres`, не к `css`):

```
DROP DATABASE IF EXISTS css WITH (FORCE);
CREATE DATABASE css OWNER css;
```

```
mvn -q verify
mvn spring-boot:run
```

Проверка руками:

```
curl -i -X POST localhost:8080/api/v1/vehicle-requests -H "Content-Type: application/json" -d "{\"businessKey\":\"VR-1042\",\"purpose\":\"Поездка в аэропорт\"}"
curl -i localhost:8080/actuator/health
```
