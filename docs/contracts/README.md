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

[Контракт Prowlarr 3.1.0.5799](https://github.com/Prowlarr/Prowlarr/blob/v3.1.0.5799/src/Prowlarr.Api.V1/ProviderControllerBase.cs).
