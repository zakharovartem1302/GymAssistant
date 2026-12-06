# GymAssistant — веб-сайт на Java (Java Basic)

Персональный фитнес-помощник для ведения тренировок, подсчёта калорий/БЖУ, отслеживания прогресса веса и управления контентом через админ-панель.

## Соответствие требованиям задания
1. **Не онлайн-магазин** — веб-приложение для фитнеса, тренировок и контроля питания с ИИ-помощником.
2. **Регистрация и вход** — создание аккаунта, вход, выход, хеширование паролей (`SHA-256`), сессии (`HttpOnly` cookie), роли `USER` и `ADMIN`.
3. **Админ-панель для управления контентом** — доступна только администратору (`ADMIN`):
   - настройка системного промпта и правил/запретов ИИ (влияют на ответы ИИ в реальном времени);
   - редактирование главного баннера / «Совета дня» (в т.ч. для нативных интеграций) и управление статьями;
   - статистика сайта, состояние сервера/БД, журнал событий и управление пользователями.
4. **База данных** — встроенная реляционная SQL-база **H2** (`data/gymassistant.mv.db`), работающая через стандартный **JDBC** (`PreparedStatement`), 9 таблиц.

## Быстрый запуск
1. Дважды кликните на **`start.bat`** (требуется установленная Java 8 или выше).
2. В браузере автоматически откроется **`http://localhost:8080`**.

## Готовые аккаунты для демонстрации
- **Администратор**: логин `admin`, пароль `admin123`
- **Обычный пользователь**: логин `student`, пароль `student123`
- Также можно зарегистрировать любого нового пользователя прямо на сайте.

## Языки интерфейса
В правом верхнем углу доступно мгновенное переключение между **Русским (RU)**, **Қазақша (ҚАЗ)** и **English (EN)**.

## Структура исходного кода (`src/`)
- `com/gymassistant/Main.java` — точка входа, инициализация БД и встроенного HTTP-сервера.
- `com/gymassistant/db/Database.java` — слой работы с H2 SQL через JDBC.
- `com/gymassistant/security/AuthService.java` — хеширование паролей и генерация токенов.
- `com/gymassistant/ai/FitnessAiEngine.java` — встроенный ИИ-движок (КБЖУ, разбор еды, анализ тренировок, применение правил админа).
- `com/gymassistant/web/ApiHandler.java` — REST API, авторизация, проверка прав администратора и раздача статики.
- `com/gymassistant/util/JsonUtil.java` — сериализация и парсинг JSON без сторонних библиотек.
- `web/` — фронтенд (`index.html`, `css/style.css`, `js/i18n.js`, `js/app.js`).
@media (max-width: 768px) {
    .topbar-inner { flex-wrap: wrap !important; gap: 8px !important; }
    .topbar-right { display: contents !important; }
    .theme-btn { margin-left: auto !important; }
    .user-pill {
        flex-basis: 100% !important;
        width: 100% !important;
        justify-content: space-between !important;
        padding: 6px 8px 6px 12px !important;
        border-radius: 12px !important;
    }
    #header-user-name {
        flex: 1 !important;
        min-width: 0 !important;
        max-width: none !important;
        overflow: hidden !important;
        text-overflow: ellipsis !important;
        white-space: nowrap !important;
    }
    #btn-logout { flex-shrink: 0 !important; }
}
