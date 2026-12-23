# Плеер MJ Watch 0.13.32

## Сценарии Figma

Размеры области плеера в макетах составляют 873 × 393 для телефона и 960 × 540 для ТВ. Подписи над кадрами не входят в интерфейс. Прогресс, дорожки, серии и варианты качества определяет источник.

### Android

- [Загрузка · расчёт времени](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=171-40) — Пока плеер рассчитывает время, по названию проходит блик. Здесь он за пределами букв.
- [Загрузка · есть оценка времени](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=171-54) — При 5% подсветка ещё у левого края логотипа. Внизу видны процент и оставшееся время.
- [Пауза](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=156-12) — Воспроизведение остановлено на 0:02. На первой серии кнопка предыдущей серии недоступна.
- [Воспроизведение](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=156-68) — Центральная кнопка меняется на «Пауза». Таймлайн показывает текущую позицию и буфер.
- [Управление скрыто](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=156-127) — Остаётся видео. Одно касание возвращает заголовок, таймлайн и кнопки.
- [Двойное касание слева](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=156-136) — Шаг — 10 секунд. С 0:02 до начала файла доступны 2 секунды, их и показывает подсказка.
- [Серии](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=156-201) — Вкладка сезона меняет список. Отметка «Сейчас» стоит на текущей серии.
- [Звук](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=156-224) — Открытие панели занимает 180 мс, закрытие — 130 мс. Галочка отмечает выбранную дорожку.
- [Субтитры · дорожек нет](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=156-244) — Демо MP4 без субтитров. «Оформление» доступно из этой панели.
- [Оформление субтитров](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=156-262) — Стиль, размер и положение меняются отдельно. Слева виден пример.
- [Стиль субтитров](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=156-293) — Список прокручивается. Выбор применяет стиль и возвращает в «Оформление субтитров».
- [Размер субтитров](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=156-321) — Четыре размера от «Маленький» до «Очень крупный». Текущий размер отмечен галочкой.
- [Положение субтитров](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=156-347) — Доступны «Выше», «Обычное» и «Ниже». Положение сохраняется в настройках плеера.
- [Видео](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=156-376) — «Автопереход» переключается в этой панели. Остальные строки открывают отдельные списки.
- [Скорость](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=156-420) — Скорость меняется сразу. В обычном просмотре плеер запоминает значение.
- [Масштаб](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=156-446) — «Вписать», «Заполнить» и «Растянуть». Плеер применяет выбор сразу.
- [Буфер](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=156-467) — Размер применяется при следующем запуске видео. Рекомендация и максимум зависят от устройства.
- [Пропуск фрагментов](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=156-492) — Типы фрагментов переключаются отдельно. Начало и длительность автопропуска имеют свои меню.
- [Начало автопропуска](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=156-543) — Начать отсчёт в момент метки, за 5 секунд до неё или отключить автопропуск.
- [Время отсчёта](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=156-566) — Доступны 5, 10, 15 секунд или пропуск сразу.

### Android TV

- [Пауза · фокус на воспроизведении](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=157-12) — OK запускает видео. Вверх переводит фокус на шкалу.
- [Воспроизведение · фокус на паузе](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=157-66) — В том же месте теперь кнопка паузы. Повторное OK приостанавливает видео.
- [Управление скрыто](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=157-121) — Панели и градиенты скрываются. Стрелки возвращают управление, OK управляет воспроизведением.
- [Шкала · фокус без перемотки](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=157-128) — Фокус на бегунке. Влево и вправо начинают предпросмотр новой позиции.
- [Предпросмотр перемотки](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=157-183) — В примере шкала показывает 0:10. OK подтверждает переход, «Назад» отменяет предпросмотр.
- [Предложение следующей серии](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=157-237) — ОК запускает следующую серию. Крестик отменяет переход. При выключенном автопереходе таймера нет.
- [Серии · карточки с кадрами](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=168-2) — Если в сезоне есть хотя бы один кадр серии, TV показывает карточки. Фокус на серии 2, текущая — серия 1.
- [Серии · список без кадров](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=157-303) — Если нет кадров, серии идут списком. В рамке видны номер серии, сезон и отметка «Сейчас».
- [Звук · выбрана единственная дорожка](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=157-325) — Галочка — выбранная дорожка. Контур — текущая строка пульта.
- [Субтитры · дорожек нет](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=157-345) — Демо MP4 не содержит субтитров. «Оформление» остаётся доступным и получает фокус.
- [Назад · фокус снова на «Субтитры»](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=157-361) — Закрытие панели возвращает управление и фокус на кнопку, с которой её открыли.
- [Оформление субтитров](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=157-417) — Стиль, размер и положение настроены так же, как на телефоне. Пример виден слева.
- [Стиль субтитров](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=166-5) — Галочка отмечает текущий стиль. OK применяет выбор и возвращает к оформлению.
- [Размер субтитров](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=166-45) — Плеер меняет размер примера и сохраняет выбор.
- [Положение субтитров](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=166-81) — Плеер показывает пример над нижним краем видео. Выбор сохраняется.
- [Видео · фокус на «Скорость»](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=157-451) — Скорость и масштаб показывают текущее значение. «Автопереход» переключается прямо здесь.
- [Скорость · выбрано 1×, фокус на 0.5×](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=157-493) — Стрелки перемещают контур. Галочка меняется только после подтверждения выбора.
- [Масштаб](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=157-518) — Выбор меняет способ заполнения экрана и сохраняется в настройках.
- [Назад · фокус снова на «Видео»](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=157-539) — Плеер сохраняет позицию и состояние паузы при открытии и закрытии настроек.
- [Пропуск фрагментов](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=162-3) — OK переключает тип фрагмента. Строки со стрелкой открывают отдельное меню.
- [Время отсчёта](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=162-63) — После выбора отсчёта плеер возвращает фокус на строку «Время отсчёта».
- [Буфер](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=166-116) — В макете рекомендация составляет 29 МиБ. Размер применяется со следующего запуска.
- [Начало автопропуска](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=166-147) — OK сохраняет момент запуска отсчёта или отключает автопропуск.

### Прототип Android

- [Плеер · пауза](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=180-4)
- [Звук · открыто](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=180-172)

### Прототип ТВ

- [Фокус · Серии](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=181-60)
- [Серии · открыто](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=181-116)
- [Фокус · Субтитры](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=181-190)
- [Субтитры · открыто](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=181-246)
- [Фокус · Звук](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=181-272)
- [Звук · открыто](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=181-328)
- [Фокус · Видео](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=181-360)
- [Видео · открыто](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=181-416)

### Следующая серия на ТВ (2×)

- [Перейти сейчас](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=190-43)
- [Остаться на этой серии](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=190-64)
- [Автопереход выключен](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=190-85)

### Пропуск на Android

- [С отсчётом](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=201-115) — На основной кнопке видны значок и оставшееся время. Размер 76 × 48 dp при одной цифре. Для двух цифр ширина увеличивается. Справа через 6 dp расположен отдельный крестик 48 × 48 dp. Обе кнопки находятся над блоком управления.
- [Без отсчёта при скрытом управлении](https://www.figma.com/design/fDOgm67hf2hsgKT5PQzKFw/MJ-Watch?node-id=201-177) — Две кнопки 48 × 48 dp. От безопасной границы экрана отступ справа 20 dp и снизу 16 dp. Крестик отменяет предложение только для текущего фрагмента.
