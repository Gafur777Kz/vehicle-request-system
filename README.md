# Vehicle Request System

## Product

Мы делаем систему заявок на служебные машины. Сотрудники компании отслеживают в ней свои заявки на поездки: сотрудник создаёт заявку, руководитель её согласует, а диспетчер потом назначает машину.

Проект на Java 21 и Spring Boot 3.4, база PostgreSQL, миграции через Flyway.

## Core item

Главная сущность — заявка на машину (`VehicleRequest`). У неё есть id (UUID), номер для людей вроде `VR-1042` (колонка `business_key`), цель поездки (`purpose`) и статус.

Статусы идут так: `DRAFT` → `SUBMITTED` → `APPROVED` → `ASSIGNED` → `COMPLETED`. Из `SUBMITTED` заявку ещё можно отклонить в `REJECTED`.

## Status table

| Из | В | Можно? |
|---|---|---|
| `DRAFT` | `SUBMITTED` | да |
| `SUBMITTED` | `APPROVED` | да |
| `DRAFT` | `APPROVED` | нет |
| `COMPLETED` | `DRAFT` | нет |

Эти четыре строки проверяет `VehicleRequestPolicyTest` через `@CsvSource`.

## Forbidden — why

`DRAFT` → `APPROVED` нельзя, потому что руководитель ещё не видел заявку: сотрудник её даже не отправил.

`COMPLETED` → `DRAFT` нельзя, потому что поездка уже была. Для новой поездки нужно создать новую заявку.

Какие переходы разрешены, решает `VehicleRequestPolicy`. Правила собраны через интерфейс `Rule`. `TransitionRule` проверяет переходы по `VehicleRequestPolicy`, а `ClosedRequestRule` не даёт трогать заявки в `COMPLETED` и `REJECTED`. Оба правила соединяются в `RuleConfig`.

## Architecture

Это один модульный монолит: одна программа и одна база PostgreSQL. Модули внутри — это пакеты:

- `domain` — заявка, статусы, правила и ошибки домена. Тут нет ни Spring, ни JPA;
- `persistence` — хранение заявок через JPA;
- `config` — сервис заявок, безопасность, пользователи и пароли;
- `handler` — REST API и страница;
- `client` — HTTP-клиент к сервису диспетчера.

Внешние системы: сервис диспетчера (ему уходит уведомление после согласования) и база PostgreSQL на Neon.

Отдельным сервисом позже можно сделать уведомления диспетчеру: они уже идут через порт `NotificationPort` и не влияют на статус заявки. Сейчас мы это не выносим: для двух человек второй сервис — это второй деплой, вторая база и сетевые ошибки между ними, а пользы пока нет.

## База данных

Таблицы создаёт Flyway, Hibernate их только проверяет (`ddl-auto: validate`).

Миграция `V1__create_vehicle_request.sql` создаёт таблицу `vehicle_request`. Номер заявки там `UNIQUE`, поэтому две заявки с одним номером сохранить нельзя. На статус стоит `CHECK` с теми же шестью статусами.

Миграция `V2__create_users.sql` создаёт таблицу `users`. В ней имя пользователя, BCrypt-хеш пароля и роль (`EMPLOYEE` или `MANAGER`). Самих паролей в базе нет, только хеши. Имена и хеши тоже не записаны в SQL: Flyway подставляет их из настроек. Для ноутбука они лежат в `application-dev.yaml`, а на сервере приходят из переменных окружения `CSS_EMPLOYEE_LOGIN`, `CSS_EMPLOYEE_HASH`, `CSS_MANAGER_LOGIN`, `CSS_MANAGER_HASH`. Таблицу пользователей мы добавили по требованию преподавателя.

Миграция `V3__temporary_password.sql` добавляет в `users` колонку `must_change_password`. Пароль, который выдали пользователю, временный: пока флаг `true`, вход не выдаёт токен. V1 и V2 мы не меняли.

Миграция `V4__more_employees.sql` добавляет ещё сотрудников, всего их 6 и один руководитель. Их имена не записаны в SQL: они приходят одной строкой через запятую. На ноутбуке это `employee2,employee3,employee4,employee5,employee6` из `application-dev.yaml`, на сервере переменная `CSS_EXTRA_EMPLOYEES`. Временный пароль у них тот же, что у `employee`, и при первом входе каждый меняет его на свой. V2 мы не трогали, потому что она уже применена: Flyway сравнивает контрольную сумму и не запустит приложение, если старый файл изменили.

`VehicleRequestJpaTest` проверяет откат: если в одной транзакции второй insert падает, не сохраняется ничего. А если вторая заявка с тем же номером приходит отдельно, первая остаётся.

## REST API

- `POST /api/v1/vehicle-requests` с телом `{"businessKey":"VR-1042","purpose":"Поездка в аэропорт"}` создаёт заявку и отвечает 201. Новая заявка всегда в статусе `DRAFT`.
- `GET /api/v1/vehicle-requests/{id}` возвращает заявку (200).
- `POST /api/v1/vehicle-requests/{id}/submit` отправляет заявку на согласование: `DRAFT` → `SUBMITTED`.
- `POST /api/v1/vehicle-requests/{id}/approve` согласует заявку: `SUBMITTED` → `APPROVED`. Это может только руководитель.
- `GET /api/me` показывает, кто вошёл и с какой ролью.
- `POST /api/v1/auth/change-password` с телом `{"username":"...","oldPassword":"...","newPassword":"..."}` меняет пароль и отвечает 204.

Если в теле пустое поле или цель длиннее 120 символов, будет 400. Если в адресе не UUID, тоже 400. Если заявки нет — 404. Если такой номер уже есть или переход запрещён — 409.

Любая ошибка выглядит одинаково: `{"code": "...", "message": "...", "correlationId": "..."}`.

Swagger открывается по адресу `http://localhost:8080/swagger-ui.html`.

## Безопасность

Вход: `POST /api/v1/auth/login` с телом `{"username":"employee","password":"..."}`. В ответ приходит JWT-токен, он живёт 15 минут. Дальше каждый запрос отправляется с заголовком `Authorization: Bearer <токен>`.

| Роль | Что может |
|---|---|
| `EMPLOYEE` | создать, прочитать и отправить заявку |
| `MANAGER` | всё то же и согласовать (`POST /api/v1/vehicle-requests/{id}/approve`) |

Согласование — закрытое действие: его может сделать только `MANAGER`.

Учебные пользователи на ноутбуке: `employee` и `employee2` … `employee6` с паролем `employee-dev`, `manager` с паролем `manager-dev`. Это временные пароли.

### Временный пароль

1. Пользователь входит с временным паролем. Пароль верный, но вместо токена приходит 403 `PASSWORD_CHANGE_REQUIRED`.
2. Он отправляет `POST /api/v1/auth/change-password`: имя, старый пароль и новый (от 8 до 72 символов, не такой же, как старый). Токена у него ещё нет, поэтому личность подтверждается старым паролем. Этот адрес открыт без токена.
3. В таблице `users` записывается новый BCrypt-хеш, флаг снимается. Ответ 204.
4. Теперь вход с новым паролем выдаёт токен, а старый пароль даёт 401.

Неверный старый пароль даёт тот же 401 `bad username or password`, хеш не меняется. Короткий пароль даёт 400 `VALIDATION`. Это проверяет `PasswordChangeTest`.

Без токена запрос получает 401. Если сотрудник пытается согласовать заявку, будет 403, и статус заявки не меняется. Неизвестный пользователь и неверный пароль дают один и тот же ответ, 401 `bad username or password`, чтобы нельзя было подбирать логины.

Без токена открыты только вход, смена пароля, страница `/`, Swagger и `/actuator/health` с `/actuator/info`. Всё остальное закрыто.

Правило для approve стоит выше общего правила для `/api/v1/**`, иначе сотрудник смог бы согласовать заявку. На методе `approve` в сервисе ещё стоит `@PreAuthorize`, это второй замок.

Токен подписывается секретом по алгоритму HS256. На ноутбуке секрет лежит в `application-dev.yaml`, на сервере берётся из переменной `CSS_JWT_SECRET`. Если секрет короче 32 символов, приложение не запустится. Кто выдал токен и сколько он живёт, задано в `application.yaml`.

## Страница

Страница лежит в `src/main/resources/static/` и открывается тем же приложением на `/`: на ноутбуке `http://localhost:8080/`, на сервере https://vehicle-request-system.onrender.com/.

До входа на ней видно название системы, две роли и учебные имена пользователей (dev-only). Если пароль временный, страница сама показывает форму смены пароля. После входа сверху видно имя, роль и срок токена (15 минут). Кнопку Approve видит только `MANAGER`, но сервер всё равно проверяет роль сам: запрос сотрудника на approve получит 403, это проверяет `PlatformTest`. Ответ сервера (HTTP-статус, статус заявки или `code`, `message`, `correlationId`) показывается в панели справа внизу, её можно свернуть. Токен хранится только в переменной JavaScript, после выхода он выбрасывается, и следующий запрос получает 401.

## Настройки

`application.yaml` — общие настройки для всех запусков, паролей там нет. `application-dev.yaml` — для ноутбука и GitHub Actions, включается по умолчанию. `application-prod.yaml` — для сервера, там все значения берутся из переменных окружения и значений по умолчанию нет.

В Java-коде нет ни паролей, ни секретов, ни адресов.

Наружу открыты только `/actuator/health` и `/actuator/info`. Адреса `/actuator/env`, `/actuator/metrics` и `/actuator/heapdump` отвечают 404.

## Downstream: уведомление диспетчеру

Когда руководитель согласовал заявку, мы сообщаем сервису диспетчера, что можно назначать машину. Для этого делаем `POST /notifications` на адрес из `app.downstream.base-url`. В теле только id заявки и статусы: `{"requestId":"...","from":"SUBMITTED","to":"APPROVED"}`.

Это побочное действие после commit, а не обязательная проверка. Согласует руководитель, диспетчер об этом только узнаёт. Поэтому **если диспетчер не ответил вовремя, согласование не отменяется: заявка остаётся `APPROVED`, а клиент получает 200**. То же самое, если диспетчер ответил ошибкой 4xx или 5xx. В лог пишется одна строка `dispatcher not notified` с correlationId. Ошибки 503 и 422 у approve не бывает.

Уведомление уходит только после того, как статус `APPROVED` сохранён в базе. Если согласовать заявку второй раз, мы вернём 200 и диспетчеру второй раз писать не будем.

Клиент `RestClient` собирается из `DownstreamProperties`. Время ожидания на подключение и на ответ берётся из `app.downstream.timeout`, на ноутбуке это 2 секунды. Таймаут, отказ соединения, 429 и 5xx превращаются в `DownstreamUnavailable`, остальные 4xx — в `DownstreamRejected`. Оба исключения лежат в `domain`. POST делается один раз, без повторов. Чтения у соседа у нас нет, поэтому повторять нечего.

## Correlation id

`CorrelationFilter` стоит самым первым, раньше Spring Security. Он берёт `X-Correlation-Id` от клиента, а если заголовка нет, он длиннее 64 символов или с пробелом — создаёт новый UUID. Этот же id попадает в заголовок ответа, в тело ошибки (в том числе у 401 и 403), в запрос к диспетчеру и в строку лога. Для ручных проверок мы используем префикс `vrs-`, например `vrs-4421`.

Мы отдаём два сигнала: логи и метрики. В каждой строке лога есть `correlationId=...`, а цели поездки, паролей и токенов там нет. Метрики считает сам Spring Boot по вызовам `RestClient`, но наружу `/actuator/metrics` не открыт.

## Тесты

`HttpNotificationClientTest` поднимает настоящий маленький HTTP-сервер на `127.0.0.1`, без Spring и без базы. Сервер думает 1 секунду, а клиент ждёт только 200 мс и получает `DownstreamUnavailable`. Ответы 503 и 429 тоже дают `DownstreamUnavailable`, 400 даёт `DownstreamRejected`, и каждый раз уходит ровно один POST. Ещё тест проверяет, что correlationId доходит до диспетчера. Значение 200 мс есть только в тесте, в `application-dev.yaml` по-прежнему 2 секунды.

`ApproveNotificationTest` работает с настоящей базой, а диспетчер там подменён. Если диспетчер упал или отказал, заявка всё равно `APPROVED`, а повторный approve его не вызывает. Если переход запрещён, уведомления нет.

`CorrelationFilterTest` проверяет, что наш id возвращается, плохой id заменяется одним UUID, а 401 и 403 используют тот же id.

`PasswordChangeTest` проверяет временный пароль на настоящей базе: до смены 403 и токена нет, после смены работает только новый пароль, в базе новый BCrypt-хеш.

`SecurityRulesTest` и `VehicleRequestControllerTest` проверяют правила доступа и ответы 201, 400, 401, 403, 404 и 409. `PlatformTest` поднимает всё приложение с настоящей базой и настоящим логином.

Запуск всех тестов: `mvn -q verify`.

## Docker

Образ собирается в два шага. Сначала Maven собирает jar, а в итоговом образе остаются только Java и этот jar. Приложение запускается от пользователя `app`, не от root. Паролей и секретов в образе нет. База в образ не входит, это PostgreSQL на ноутбуке.

```
docker build -t vehicle-request-system:local .
```

Запуск в PowerShell. Хеши стоят в одинарных кавычках, иначе PowerShell испортит знак `$`:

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
  -e CSS_EXTRA_EMPLOYEES=employee2,employee3,employee4,employee5,employee6 `
  vehicle-request-system:local
```

Здесь учебные значения с ноутбука, настоящего секрета в этом файле нет.

После запуска `http://localhost:8080/actuator/health` отвечает 200 `{"status":"UP"}`, а `http://localhost:8080/actuator/env` отвечает 404.

## GitHub Actions (CI и CD)

В файле `.github/workflows/ci.yml` две задачи.

`verify` — это CI. На каждый push и pull request GitHub поднимает PostgreSQL 16 и запускает `mvn -B -ntp verify`, то есть все тесты, на профиле `dev`. Красный verify значит, что мержить нельзя.

`deploy` — это CD. Он запускается только после зелёного `verify` и только при push в `main`. Он отправляет POST на deploy hook Render, и Render собирает и запускает новую версию. На pull request и на красном `main` deploy пропускается, и на Render остаётся старая версия. Адрес hook хранится в секрете GitHub `RENDER_DEPLOY_HOOK`, в коде его нет. Auto-deploy на Render выключен, поэтому этот job — единственный способ выкатить новую версию.

Зелёный запуск: https://github.com/Gafur777Kz/vehicle-request-system/actions/runs/47381238297

## Сервер: Render и Neon

Приложение: https://vehicle-request-system.onrender.com (страница и API на одном адресе).

- `https://vehicle-request-system.onrender.com/actuator/health` → 200 `{"status":"UP"}`
- `https://vehicle-request-system.onrender.com/actuator/env` → 404

Приложение работает на Render как Docker web service: Render собирает наш `Dockerfile` (ветка `main`, health check `/actuator/health`, профиль `prod`).

База PostgreSQL 16 вынесена отдельно, на Neon (регион Frankfurt, как и Render). **База создана: 12.12.2026.** Бесплатная база на Neon не удаляется через 30 дней, как было на Render. Таблицы в ней создал Flyway при первом запуске. Реальных ИИН и личных данных в ней нет.

Переменные окружения заданы в панели Render, в git только их имена: `SPRING_PROFILES_ACTIVE=prod`, `CSS_DB_URL` (адрес Neon в формате `jdbc:postgresql://...neon.tech:5432/neondb?sslmode=require`, без пароля), `CSS_DB_USER`, `CSS_DB_PASSWORD`, `CSS_JWT_SECRET`, `APP_DOWNSTREAM_BASEURL`, `CSS_EMPLOYEE_LOGIN`, `CSS_EMPLOYEE_HASH`, `CSS_MANAGER_LOGIN`, `CSS_MANAGER_HASH`, `CSS_EXTRA_EMPLOYEES` (имена остальных сотрудников через запятую). `PORT` задаёт сам Render, приложение читает его через `server.port: ${PORT:8080}`.

Ограничения бесплатных тарифов: сервис на Render засыпает после 15 минут без запросов, первый запрос после этого ждёт около минуты. База на Neon тоже засыпает через 5 минут и просыпается за пару секунд. Перед показом нужно один раз открыть адрес, чтобы его разбудить.

## Заморозка

После того как публичный адрес на Render отвечает health 200, а Actions зелёный, проект заморожен. До защиты делаем только исправления ошибок, README, диаграмму и CHANGELOG. Что вошло в проект, написано в `CHANGELOG.md`.

После заморозки по требованию преподавателя мы сделали: базу на Neon вместо Render, временный пароль со сменой и новый вид страницы. Это записано в `CHANGELOG.md`.

## Как запустить на ноутбуке

Нужен PostgreSQL на `localhost:5432`: база `css`, пользователь `css`, пароль `css`. Можно поднять его в Docker:

```
docker run -d --name css-pg -p 5432:5432 -e POSTGRES_USER=css -e POSTGRES_PASSWORD=css -e POSTGRES_DB=css postgres:16
```

Потом:

```
mvn -q verify
mvn spring-boot:run
```

Если Flyway ругается на старую таблицу, базу можно пересоздать (подключившись к базе `postgres`, а не `css`):

```
DROP DATABASE IF EXISTS css WITH (FORCE);
CREATE DATABASE css OWNER css;
```

Откат транзакции руками в psql показан в `docs/rollback-demo.sql`.
