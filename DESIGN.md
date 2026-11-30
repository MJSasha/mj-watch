---
name: MJWatch
description: Фильмы, сериалы и подбор раздач на телефоне, планшете и Android TV.
colors:
  primary-dark: "#31F5C8"
  on-primary-dark: "#161622"
  primary-container-dark: "#06543F"
  tertiary-dark: "#73E6F2"
  tertiary-container-dark: "#19404A"
  background-dark: "#161622"
  surface-dark: "#222232"
  surface-high-dark: "#2B2C40"
  on-surface-dark: "#F4F4FA"
  muted-dark: "#B6BACD"
  outline-dark: "#777A92"
  error-dark: "#FFB4AB"
  warning-dark: "#F1C879"
  primary-light: "#00674F"
  on-primary-light: "#FFFFFF"
  primary-container-light: "#C8F5E5"
  tertiary-light: "#006273"
  tertiary-container-light: "#D1F2F6"
  background-light: "#F7F9F8"
  surface-light: "#ECF0EF"
  surface-high-light: "#E0E8E5"
  on-surface-light: "#172420"
  muted-light: "#455650"
  outline-light: "#64776F"
  error-light: "#A32323"
  warning-light: "#775500"
typography:
  headline-large:
    fontFamily: "Roboto, sans-serif"
    fontSize: "34px"
    fontWeight: 700
    lineHeight: "40px"
  headline-medium:
    fontFamily: "Roboto, sans-serif"
    fontSize: "28px"
    fontWeight: 700
    lineHeight: "36px"
  title-large:
    fontFamily: "Roboto, sans-serif"
    fontSize: "22px"
    fontWeight: 700
    lineHeight: "28px"
  title-medium:
    fontFamily: "Roboto, sans-serif"
    fontSize: "18px"
    fontWeight: 500
    lineHeight: "24px"
  body-large:
    fontFamily: "Roboto, sans-serif"
    fontSize: "16px"
    lineHeight: "24px"
  body-medium:
    fontFamily: "Roboto, sans-serif"
    fontSize: "14px"
    lineHeight: "20px"
  body-small:
    fontFamily: "Roboto, sans-serif"
    fontSize: "12px"
    lineHeight: "16px"
  label-large:
    fontFamily: "Roboto, sans-serif"
    fontSize: "14px"
    fontWeight: 500
    lineHeight: "20px"
rounded:
  badge-outline: "4px"
  badge: "8px"
  small: "12px"
  medium: "16px"
  large: "20px"
  floating-nav: "22px"
  extra-large: "28px"
spacing:
  xs: "4px"
  sm: "8px"
  md: "12px"
  lg: "16px"
  xl: "20px"
  xxl: "24px"
components:
  tv-action-primary-dark:
    backgroundColor: "{colors.primary-dark}"
    textColor: "{colors.on-primary-dark}"
    typography: "{typography.title-medium}"
    rounded: "{rounded.medium}"
    padding: "12px 24px"
    height: "52px"
  tv-action-primary-light:
    backgroundColor: "{colors.primary-light}"
    textColor: "{colors.on-primary-light}"
    typography: "{typography.title-medium}"
    rounded: "{rounded.medium}"
    padding: "12px 24px"
    height: "52px"
  tv-action-secondary-dark:
    backgroundColor: "{colors.surface-dark}"
    textColor: "{colors.on-surface-dark}"
    typography: "{typography.title-medium}"
    rounded: "{rounded.medium}"
    padding: "12px 20px"
    height: "48px"
  tv-action-secondary-light:
    backgroundColor: "{colors.surface-light}"
    textColor: "{colors.on-surface-light}"
    typography: "{typography.title-medium}"
    rounded: "{rounded.medium}"
    padding: "12px 20px"
    height: "48px"
  search-field:
    rounded: "{rounded.extra-large}"
    height: "64px"
  filter-chip-dark:
    backgroundColor: "{colors.surface-dark}"
    textColor: "{colors.muted-dark}"
    rounded: "{rounded.small}"
    height: "48px"
  filter-chip-selected-dark:
    backgroundColor: "{colors.primary-container-dark}"
    textColor: "{colors.primary-dark}"
    rounded: "{rounded.small}"
    height: "48px"
  release-card-dark:
    backgroundColor: "{colors.surface-dark}"
    textColor: "{colors.on-surface-dark}"
    rounded: "{rounded.medium}"
    padding: "{spacing.lg}"
  bottom-nav-dark:
    backgroundColor: "{colors.surface-dark}"
    textColor: "{colors.muted-dark}"
    rounded: "{rounded.floating-nav}"
    height: "52px"
  badge-dark:
    backgroundColor: "{colors.surface-high-dark}"
    textColor: "{colors.muted-dark}"
    typography: "{typography.body-small}"
    rounded: "{rounded.badge}"
    padding: "4px 8px"
  resolution-badge-dark:
    backgroundColor: "color-mix(in srgb, #2B2C40 92%, #F4F4FA)"
    textColor: "{colors.muted-dark}"
    rounded: "{rounded.badge-outline}"
    padding: "4px 8px"
---

# Design System: MJWatch

## Overview

**Creative North Star: "Каталог и плеер"**

Спокойный каталог даёт место выразительным постерам и кадрам, по которым зритель узнаёт фильм или сериал. На однотонных поверхностях удобно сравнивать раздачи, читать метаданные и выбирать действие. Выбор и фокус отчётливо видны, в том числе при управлении пультом.

Телефон, планшет и Android TV используют общую систему ролей Material 3. Компоновка зависит от устройства и способа ввода. Плеер использует тёмные элементы поверх видео при любой теме приложения.

**Key Characteristics:**

- Постеры и кадры на главной и в карточках фильмов.
- Плотные метаданные раздач с качеством и числом сидов в начале строки.
- Отчётливый фокус Android TV при неизменных размерах кнопок.

Область документа — Android-приложение на ревизии `396b7dc` (0.12.70). Источник значений — код Compose и плеера. Архивные [снимки телефона](docs/images/showcase-1.png), [планшета](docs/images/tablet.png) и [TV-кнопок](docs/testing/tv-buttons/tv-buttons/dark.png) показывают структуру и прежние состояния. В старых снимках планшета и TV использовалась лаймовая палитра. Новый снимок этой ревизии не получен. В примерах Impeccable единицы `px` представляют соответствующие числа из Android `dp` и `sp`. Высоты кнопок, чипов и поля поиска обозначают минимумы.

## Colors

- **Основной акцент.** Яркая мята в тёмной теме (`primary-dark`), глубокий зелёный в светлой (`primary-light`). Используется для главных действий, индикаторов, выделения выбранного пункта и большинства контуров фокуса. Для текста на сплошной заливке используется `onPrimary`.
- **Вторичные роли.** Material `secondary` совпадает с `primary`. Нейтральный `secondaryContainer` берётся из верхнего уровня поверхностей.
- **Дополнительный акцент.** Голубой в тёмной теме и глубокий сине-зелёный в светлой составляют пару `tertiary` и `tertiaryContainer`. Основной выбор остаётся в ролях `primary` и `primaryContainer`.
- **Нейтральные поверхности.** В тёмной теме подложка чернильная, карточки и верхние слои светлее. В светлой теме почти белый фон сочетается с прохладными серо-зелёными поверхностями. `onSurface` предназначен для основного текста, `onSurfaceVariant` — для метаданных, `outline` — для границ.
- **Состояния.** Роли `error` и `errorContainer` используются для ошибок. Янтарный тон в тёмной теме и охра в светлой выделяют предупреждения, например нулевое число сидов. Положительное число сидов выделяется через `primaryContainer`.

Пары цветов и выбор темы по настройке приложения определены в [Theme.kt](design-system/src/main/java/dev/mjwatch/designsystem/Theme.kt). `onPrimaryContainer` совпадает с `primary` в обеих темах.

## Typography

Тема использует системный Android SansSerif (обычно Roboto). Для заголовков применяются полужирные роли 34/40 и 28/36 sp (700). Заголовки разделов используют 22/28 sp (700), а текст кнопок TV — 18/24 sp (500). Для основного текста предусмотрены 16/24 и 14/20 sp. Компактные метаданные используют 12/16 sp, подписи действий — 14/20 sp (500). Размеры текста в Android задаются в `sp`.

Карточка раздачи показывает название полужирным в пределах двух строк (16 sp на телефоне и планшете, 17 sp на TV, межстрочный интервал 22 sp). В логотипе `MJ` использует основной цвет темы, а `Watch` — цвет текущего текста.

## Layout

- Компактные экраны используют плавающую нижнюю панель там, где она предусмотрена навигацией. Панель скрывается при открытии клавиатуры. На широком сенсорном экране боковая панель используется при ширине от 600 dp, высоте от 480 dp и закрытой клавиатуре.
- При ширине от 840 dp карточка фильма, открытая из поиска, может соседствовать с результатами. На более узком сенсорном экране выбор раздачи открывается поверх карточки фильма. Отдельные рабочие панели могут ограничиваться шириной 640 dp.
- На Android TV используется боковая навигация. Ширины ряда TV-элементов масштабируются относительно 1280 dp через `tvUnit`, в том числе внешний отступ на базе 40 dp. Постеры в поиске на TV идут по четыре в ряд. На сенсорных экранах число колонок вычисляется из ширины области на основе шага 180 dp и ограничивается диапазоном 2–6.
- Основной горизонтальный отступ сенсорной оболочки — 20 dp. Между метками раздачи — 8 dp, при переносе между строками — 4 dp. Внутренний отступ карточки раздачи — 16 dp на сенсорных экранах и 18 dp на TV.

## Elevation & Depth

Глубину задают заливки `background`, `surface` и `surfaceContainerHigh`. Навигационная панель использует однотонную поверхность и тонкую границу при нулевом тональном подъёме. На отдельных заметных блоках используется градиент верхнего и обычного уровней поверхности. Для текста поверх кадров применяются затемняющие градиенты. В плеере затемнение сохраняет читаемость элементов поверх видео, а панель «Аудио и субтитры» на TV слегка пропускает изображение.

## Shapes

Скругление 12 dp используется у фильтров, вариантов боковой навигации и действий на сюжетном изображении. Общая карточка и кнопки TV используют 16 dp, крупные блоки — 20 dp, плавающая нижняя панель — 22 dp, поле поиска — 28 dp. У компактных меток скругление 8 dp, у обведённых меток разрешения — 4 dp. Выбранный значок нижней панели получает капсулу 60 × 32 dp.

## Components

**The Quick Release Choice Rule.** Компактные элементы помогают быстро сравнить раздачи. При переносе метаданных качество и число сидов остаются первыми.

- **Кнопки Android TV.** Основная кнопка использует `primary` и `onPrimary`, минимум 52 dp и отступы 12 × 24 dp. Вторичная использует `surface` и `onSurface`, минимум 48 dp и отступы 12 × 20 dp. Контур фокуса (2 dp) и разделитель внутри кнопки сохраняют её размер. При нажатии оттенок темнеет. Во время загрузки кнопка сохраняет фокус, показывает индикатор и блокирует повторное действие. [TvActionButton.kt](design-system/src/main/java/dev/mjwatch/designsystem/TvActionButton.kt)
- **Действия на карточке фильма.** `HeroAction` использует поверхность высотой от 44 dp внутри области нажатия от 48 dp. У главного действия сплошная заливка основным цветом. При подготовке потока индикатор занимает место иконки. [TitleDetails.kt](design-system/src/main/java/dev/mjwatch/designsystem/TitleDetails.kt)
- **Поле поиска.** Обведённое поле Material с плавающей подписью, минимумом 64 dp и радиусом 28 dp. Значок поиска находится слева, очистка запроса и голосовой ввод при наличии — справа. На TV перемещение фокуса стрелками не открывает клавиатуру. Ввод начинается после явного нажатия. Для ошибок и паролей используются штатные состояния соответствующих полей Material. [NavigationTextField.kt](design-system/src/main/java/dev/mjwatch/designsystem/NavigationTextField.kt)
- **Фильтры и метки.** Фильтр использует `surface` в обычном состоянии и `primaryContainer` при выборе. Выбор отражается в семантике. TV-фильтр получает внутренний контур при фокусе. У обычной метки отступы 4 × 8 dp и текст 12/16 sp. [VisualComponents.kt](design-system/src/main/java/dev/mjwatch/designsystem/VisualComponents.kt)
- **Карточки раздач.** Название занимает верхнюю строку или две. Метаданные идут в порядке «качество, сиды, кодек, HDR, размер, источник», если соответствующие сведения известны. Выбранная карточка получает тональную подсветку. На TV фокус обозначен контуром. Для постеров применяется отдельная обводка за пределами изображения (3 dp с выносом 5 dp, белая в тёмной теме и основного цвета в светлой). [WatchApp.kt](design-system/src/main/java/dev/mjwatch/designsystem/WatchApp.kt) · [VisualComponents.kt](design-system/src/main/java/dev/mjwatch/designsystem/VisualComponents.kt)
- **Навигация.** Нижняя панель высотой 52 dp использует значки и тональную подложку активного пункта. Боковая панель планшета использует значки с доступными именами. На TV под значками видны подписи, активный раздел имеет цветовую подложку, а фокус выделяется контуром. Кнопка «Назад» возвращает фокус к активному разделу из основного содержимого. [WatchApp.kt](design-system/src/main/java/dev/mjwatch/designsystem/WatchApp.kt)
- **Плеер.** Прогресс и ключевые состояния используют мятный акцент; элементы поверх кадра размещены на верхнем и нижнем затемнении. На TV фокус виден белым контуром, а выбор на шкале связан с положением просмотра. Панель «Аудио и субтитры» открывается у правого края TV на всю высоту. [TvPlayerControls.kt](playback/src/main/java/dev/mjwatch/playback/TvPlayerControls.kt) · [PlaybackMenu.kt](playback/src/main/java/dev/mjwatch/playback/PlaybackMenu.kt) · [CHANGELOG.md](CHANGELOG.md#01270)

## Do's and Don'ts

- **Do** Сохраняйте размеры кнопок и карточек при фокусе и нажатии на TV.
- **Do** Оставляйте качество и число сидов первыми при переносе метаданных раздачи.
- **Do** Используйте штатные системные отступы и учитывайте открытую клавиатуру.
- **Don't** Убирать контур фокуса у кнопок TV или полагаться только на цвет выбранного состояния.
- **Don't** Открывать клавиатуру при простом переходе фокуса на поле TV.
