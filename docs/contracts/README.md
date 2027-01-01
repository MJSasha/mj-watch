# Проверенные контракты

[Managed v1: HTTPS API, версии и схема данных](MANAGED-V1.md). Настройки TorrServer и TMDB доступны администратору через HTTPS API.

Клиенты Android и Android TV обращаются к серверу MJWatch по HTTPS. Поиск, каталог, метки пропуска и видео поступают через API сервера. Для входа на ТВ предусмотрены QR и файл настройки сервера. Демо использует встроенное видео.

## Серверные интеграции

TorrServer: MatriX.150 (reference), MatriX.145.2 (предоставленный live server).
SHA-256 изученных Go API 145.2 сохранены рядом, исходник https://github.com/YouROK/TorrServer/tree/MatriX.145.2/server.

`file_stats[].id` передаётся как `index`, никогда не позиция в UI. Multipart upload одного файла возвращает объект; несколько — массив. `save` в multipart не посылается: даже строка false означает save в Go endpoint. JSON add: save_to_db=false.

TMDB API v3: https://developer.themoviedb.org/reference/search-multi, ru-RU, ключ хранится на сервере в зашифрованном виде. Логотип получен без изменений с официальной страницы https://www.themoviedb.org/about/logos-attribution, условия https://developer.themoviedb.org/docs/faq. Live TMDB не тестировался без токена.

## Prowlarr

Управляемый сервер передаёт запросы поиска в `/api/v1/search`. Администратор может изменить флаг `enable` через `PUT /api/v1/indexer/bulk`.

[Контракт Prowlarr 3.2.1.5871](https://github.com/Prowlarr/Prowlarr/blob/v3.2.1.5871/src/Prowlarr.Api.V1/ProviderControllerBase.cs).

С версии сервера 0.1.43 ответ `GET /api/v1/admin/host/prowlarr/status` содержит `version`, `supportsUpdate` и состояние операции. Администратор вызывает `POST /api/v1/admin/host/prowlarr/check` с пустым объектом и получает `version`, `latestVersion` и `updateAvailable`. Для `POST /api/v1/admin/host/prowlarr/update` нужны выбранная `version`, `confirmed: true` и `adminPassword`. Сервер проверяет пароль до обращения к привилегированному процессу. Фоновое задание повторно проверяет версию у источника. Приложение отслеживает `operation.action = update` и `operation.state` через запрос состояния.

## Animetka в Managed v1

Начиная с сервера 0.1.44 и клиента 0.14.0 доступны дополнительные маршруты под `/api/v1/`. Нужны действующий сеанс MJ Watch и включённый TMDB. Приложение использует тот же доверенный HTTPS-адрес, что и для торрентов.

- `GET anime/{tv|movie}/{tmdbId}/{season}/{episode}` проверяет конкретное видео. Для фильма координаты равны `1/1`. Поля ответа `season`, `episode`, `voices` (число кандидатов), `quality` и `qualities` относятся к этой серии. Разрешение указывается в строках по вертикали. При отсутствии подтверждения, ошибке или на старом сервере клиент оставляет «Раздачи».
- `POST` по тому же пути возвращает `id`, `hash` и упорядоченный массив чисел `episodes`. Идентификатор воспроизведения принадлежит пользователю. Повторно получить очередь на ТВ можно через `GET playback/{id}?file=N`. Для синхронизации используются `metadataId=tmdb:tv:209867`, `releaseId=animetka:tmdb:tv:209867:1` и `fileId=N`, где N обозначает номер серии в сезоне TMDB. При переключении озвучки или качества ключ прогресса остаётся прежним.
- `GET playback/{id}/options?file=N[&tid=T]` проверяет наличие записи в выбранной озвучке. Возвращает `tid`, `quality`, `qualities` и `voices[]` с полями `id`, `name`, `qualities`. Интервалы `openingStartMs`–`openingEndMs` и `endingStartMs`–`endingEndMs` необязательны. При наличии конца интервала пропущенное начало равно нулю.
- `GET playback/{id}/stream?file=N&view=V&tid=T&quality=Q` выдаёт HLS для Media3. Вложенные URI содержат непрозрачный параметр `part`, привязанный к сеансу просмотра и варианту. Сервер сам разрешает ссылки, повторно проверяет адреса при переходах и обновляет временную выдачу. В API нет параметра для произвольного URL. Учётные данные MJ Watch не передаются источнику. В истории, очереди и ответах каталога нет временных URL.
- Приёмник 0.14.0 указывает `?anime=1` при POST на `remote/receiver`. Для запуска на ТВ нужен `state.supportsAnime=true`. Старые приёмники сохраняют обычный торрентный сценарий. Для Animetka недоступны загрузка и совместный просмотр.

[Проверки привязок, HLS и воспроизведения](../testing/animetka.md).

С сервера 0.1.45 при отсутствии привязки IMDb у сериала допускается подтверждение по паре TMDB и TVDB. При противоречащих идентификаторах или недоступности каталога выдачи нет. Контракт с клиентом 0.14.0 сохранён.
