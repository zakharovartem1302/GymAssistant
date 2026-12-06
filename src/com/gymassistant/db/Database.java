package com.gymassistant.db;

import com.gymassistant.security.AuthService;

import java.sql.*;
import java.time.LocalDate;
import java.util.*;

/**
 * Embedded H2 SQL database layer (JDBC) for GymAssistant.
 */
public class Database {

    private final String jdbcUrl;
    private final String dbUser = "sa";
    private final String dbPass = "";
    private final long startedAtMs = System.currentTimeMillis();

    public Database(String dbPath) {
        this.jdbcUrl = "jdbc:h2:file:" + dbPath + ";AUTO_SERVER=FALSE;DB_CLOSE_DELAY=-1";
    }

    public Connection getConnection() throws SQLException {
        return DriverManager.getConnection(jdbcUrl, dbUser, dbPass);
    }

    public long getUptimeSeconds() {
        return (System.currentTimeMillis() - startedAtMs) / 1000L;
    }

    public void init() throws Exception {
        Class.forName("org.h2.Driver");
        try (Connection c = getConnection(); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS users (" +
                    "id BIGINT AUTO_INCREMENT PRIMARY KEY," +
                    "username VARCHAR(60) UNIQUE NOT NULL," +
                    "password_hash VARCHAR(128) NOT NULL," +
                    "full_name VARCHAR(120) NOT NULL," +
                    "role VARCHAR(20) NOT NULL DEFAULT 'USER'," +
                    "goal VARCHAR(20) NOT NULL DEFAULT 'MAINTAIN'," +
                    "gender VARCHAR(10) NOT NULL DEFAULT 'MALE'," +
                    "age INT NOT NULL DEFAULT 21," +
                    "height_cm DOUBLE NOT NULL DEFAULT 175," +
                    "weight_kg DOUBLE NOT NULL DEFAULT 72," +
                    "activity_level VARCHAR(20) NOT NULL DEFAULT 'MODERATE'," +
                    "workouts_per_week INT NOT NULL DEFAULT 3," +
                    "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");

            st.execute("ALTER TABLE users ADD COLUMN IF NOT EXISTS workouts_per_week INT NOT NULL DEFAULT 3");

            st.execute("CREATE TABLE IF NOT EXISTS sessions (" +
                    "token VARCHAR(128) PRIMARY KEY," +
                    "user_id BIGINT NOT NULL," +
                    "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP," +
                    "FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE)");

            st.execute("CREATE TABLE IF NOT EXISTS workouts (" +
                    "id BIGINT AUTO_INCREMENT PRIMARY KEY," +
                    "user_id BIGINT NOT NULL," +
                    "workout_date VARCHAR(20) NOT NULL," +
                    "title VARCHAR(160) NOT NULL," +
                    "notes CLOB NOT NULL," +
                    "duration_min INT NOT NULL DEFAULT 60," +
                    "feeling VARCHAR(20) NOT NULL DEFAULT 'GOOD'," +
                    "ai_feedback CLOB," +
                    "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP," +
                    "FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE)");

            st.execute("CREATE TABLE IF NOT EXISTS meals (" +
                    "id BIGINT AUTO_INCREMENT PRIMARY KEY," +
                    "user_id BIGINT NOT NULL," +
                    "meal_date VARCHAR(20) NOT NULL," +
                    "meal_type VARCHAR(20) NOT NULL DEFAULT 'LUNCH'," +
                    "description VARCHAR(600) NOT NULL," +
                    "calories DOUBLE NOT NULL," +
                    "protein DOUBLE NOT NULL," +
                    "fat DOUBLE NOT NULL," +
                    "carbs DOUBLE NOT NULL," +
                    "ai_note CLOB," +
                    "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP," +
                    "FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE)");

            st.execute("CREATE TABLE IF NOT EXISTS weight_logs (" +
                    "id BIGINT AUTO_INCREMENT PRIMARY KEY," +
                    "user_id BIGINT NOT NULL," +
                    "log_date VARCHAR(20) NOT NULL," +
                    "weight_kg DOUBLE NOT NULL," +
                    "note VARCHAR(255)," +
                    "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP," +
                    "FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE)");

            st.execute("CREATE TABLE IF NOT EXISTS ai_rules (" +
                    "id BIGINT AUTO_INCREMENT PRIMARY KEY," +
                    "title VARCHAR(160) NOT NULL," +
                    "rule_type VARCHAR(20) NOT NULL," +
                    "target_goal VARCHAR(20) NOT NULL DEFAULT 'ALL'," +
                    "keywords VARCHAR(500)," +
                    "instruction CLOB NOT NULL," +
                    "active BOOLEAN NOT NULL DEFAULT TRUE," +
                    "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");

            st.execute("CREATE TABLE IF NOT EXISTS site_settings (" +
                    "setting_key VARCHAR(80) PRIMARY KEY," +
                    "setting_value CLOB NOT NULL)");

            st.execute("CREATE TABLE IF NOT EXISTS articles (" +
                    "id BIGINT AUTO_INCREMENT PRIMARY KEY," +
                    "title VARCHAR(200) NOT NULL," +
                    "category VARCHAR(40) NOT NULL DEFAULT 'TRAINING'," +
                    "summary VARCHAR(450) NOT NULL," +
                    "content CLOB NOT NULL," +
                    "title_kk VARCHAR(200)," +
                    "summary_kk VARCHAR(450)," +
                    "content_kk CLOB," +
                    "title_en VARCHAR(200)," +
                    "summary_en VARCHAR(450)," +
                    "content_en CLOB," +
                    "published BOOLEAN NOT NULL DEFAULT TRUE," +
                    "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");

            // Safe schema migration for existing databases
            st.execute("ALTER TABLE articles ADD COLUMN IF NOT EXISTS title_kk VARCHAR(200)");
            st.execute("ALTER TABLE articles ADD COLUMN IF NOT EXISTS summary_kk VARCHAR(450)");
            st.execute("ALTER TABLE articles ADD COLUMN IF NOT EXISTS content_kk CLOB");
            st.execute("ALTER TABLE articles ADD COLUMN IF NOT EXISTS title_en VARCHAR(200)");
            st.execute("ALTER TABLE articles ADD COLUMN IF NOT EXISTS summary_en VARCHAR(450)");
            st.execute("ALTER TABLE articles ADD COLUMN IF NOT EXISTS content_en CLOB");

            st.execute("CREATE TABLE IF NOT EXISTS audit_logs (" +
                    "id BIGINT AUTO_INCREMENT PRIMARY KEY," +
                    "actor VARCHAR(80) NOT NULL," +
                    "action VARCHAR(120) NOT NULL," +
                    "details VARCHAR(400)," +
                    "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        }
        seedIfEmpty();
    }

    private void seedIfEmpty() throws SQLException {
        if (countRows("users") == 0) {
            createUser("admin", "admin123", "Администратор", "ADMIN", "MAINTAIN", "MALE", 25, 180, 78, "MODERATE", 3);
            long demoId = createUser("student", "student123", "Артём", "USER", "RECOMP", "MALE", 19, 193, 93.0, "MODERATE", 3);

            LocalDate today = LocalDate.now();
            addWeightLog(demoId, today.minusDays(21).toString(), 94.2, "Старт рекомпозиции");
            addWeightLog(demoId, today.minusDays(14).toString(), 93.8, "3 тренировки в неделю + высокий белок");
            addWeightLog(demoId, today.minusDays(7).toString(), 93.4, "Талия уменьшилась, веса растут");
            addWeightLog(demoId, today.toString(), 93.0, "Текущий вес 93 кг");

            addWorkout(demoId, today.minusDays(3).toString(),
                    "День 1 — Грудь и трицепс",
                    "Жим штанги лёжа 4x8 65 кг\nЖим гантелей на наклонной скамье 3x10 22 кг\nОтжимания на брусьях 3x12\nРазгибания рук на блоке 3x12",
                    65, "GREAT",
                    "Отличная база на грудь и трицепс! На следующую тренировку стоит нагрузить спину и заднюю цепь, чтобы сохранить осанку и баланс.");

            addWorkout(demoId, today.minusDays(1).toString(),
                    "День 2 — Спина и бицепс",
                    "Подтягивания широким хватом 4x8\nТяга штанги в наклоне 4x10 55 кг\nТяга верхнего блока к груди 3x12\nПодъём штанги на бицепс 3x10",
                    60, "GOOD",
                    "Хороший объём на спину! Ноги и кор давно не тренировались — в следующий раз запланируйте день ног.");

            addMeal(demoId, today.toString(), "BREAKFAST",
                    "Овсянка 100г, 2 яйца, банан", 618, 26.5, 17.8, 86.2,
                    "Распознано: овсянка (100 г), яйца (2 шт), банан (120 г). Хороший баланс медленных углеводов и белка с утра.");

            addMeal(demoId, today.toString(), "LUNCH",
                    "Куриная грудка 220г, гречка 180г, салат 150г", 625, 62.0, 10.4, 65.0,
                    "Распознано: куриная грудка (220 г), гречка (180 г), овощной салат (150 г). Отличный обед для набора мышц.");

            logAction("system", "INIT", "Созданы стартовые аккаунты admin и student");
        }

        // Ensure multilingual banner & prompt settings exist (also upgrades existing DB seamlessly)
        Map<String, String> existingSettings = getAllSettings();
        putSettingIfMissing(existingSettings, "banner_enabled", "true");
        putSettingIfMissing(existingSettings, "banner_badge", "Совет дня • Выгода");
        putSettingIfMissing(existingSettings, "banner_title", "В Магнуме творог 5% со скидкой — идеальный белок на вечер");
        putSettingIfMissing(existingSettings, "banner_text", "200 г творога дают ~34 г медленного казеинового белка и всего ~240 ккал. Отлично подходит и для набора мышечной массы, и для похудения без ночного голода.");
        putSettingIfMissing(existingSettings, "banner_cta", "Открыть питание");

        putSettingIfMissing(existingSettings, "banner_badge_kk", "Күн кеңесі • Тиімді ұсыныс");
        putSettingIfMissing(existingSettings, "banner_title_kk", "Магнумда 5% сүзбе жеңілдікпен — кешкі асқа тамаша ақуыз");
        putSettingIfMissing(existingSettings, "banner_text_kk", "200 г сүзбе ~34 г баяу казеин ақуызын және бар болғаны ~240 ккал береді. Бұлшықет жинауға да, арықтауға да өте қолайлы.");
        putSettingIfMissing(existingSettings, "banner_cta_kk", "Тамақтануды ашу");

        putSettingIfMissing(existingSettings, "banner_badge_en", "Daily Tip • Best Deal");
        putSettingIfMissing(existingSettings, "banner_title_en", "5% Cottage Cheese on sale at Magnum — ideal evening protein");
        putSettingIfMissing(existingSettings, "banner_text_en", "200 g of cottage cheese delivers ~34 g of slow-digesting casein protein for only ~240 kcal. Great for both muscle gain and fat loss without late-night hunger.");
        putSettingIfMissing(existingSettings, "banner_cta_en", "Open Nutrition");

        putSettingIfMissing(existingSettings, "ai_system_prompt", "Ты — внимательный и доказательный фитнес-тренер GymAssistant. Опирайся на научные данные, береги суставы пользователя, предупреждай о нереалистичных весах и травмоопасной технике, и всегда давай конкретный план упражнений на следующую тренировку.");

        if (countRows("ai_rules") == 0) {
            addAiRule(
                    "Опасные упражнения за голову",
                    "BAN",
                    "ALL",
                    "из-за головы, за голову, behind neck, бастың артына",
                    "По последним исследованиям жим и тяга штанги за голову перегружают плечевой сустав. Исключаем это упражнение и рекомендуем заменить на армейский жим перед собой или тягу к груди.",
                    true
            );
            addAiRule(
                    "Запрет экстремального голодания и жёсткого кето",
                    "BAN",
                    "CUT",
                    "голодание, голодовка, кето, только вода, 800 ккал, fasting, keto, ашығу",
                    "По современным медицинским статьям экстремальный дефицит и жёсткое голодание разрушают мышечную ткань и вызывают срывы. Используйте умеренный дефицит 15–20% от нормы.",
                    true
            );
            addAiRule(
                    "Обязательный акцент на сон и воду",
                    "GUIDELINE",
                    "ALL",
                    "сон, вода, восстановление",
                    "Мышцы растут и жир сжигается во время восстановления: старайтесь спать 7–8 часов и выпивать не менее 2 литров чистой воды в сутки.",
                    true
            );
        }

        if (countRows("articles") == 0) {
            addArticle(
                    "Как работает прогрессия нагрузок без травм",
                    "TRAINING",
                    "Почему важно увеличивать веса или повторения плавно и как фиксировать результаты в дневнике.",
                    "Прогрессия нагрузок — главный двигатель роста мышц и силы. Не пытайтесь каждую неделю добавлять по 10–20 кг на штангу: гораздо эффективнее прибавлять 1–2 повторения с тем же весом или +2.5 кг после уверенного выполнения всех подходов с чистой техникой. Ведите заметки после каждой тренировки, чтобы ИИ-помощник видел динамику и защищал от перегрузок.",
                    "Жарақатсыз жүктемені арттыру ережесі",
                    "Салмақ пен қайталау санын біртіндеп көбейту неге маңызды және күнделікті қалай жүргізу керек.",
                    "Жүктеме прогрессиясы — бұлшықет пен күш өсуінің басты қозғалтқышы. Апта сайын штангаға бірден 10–20 кг қосуға тырыспаңыз: таза техникамен барлық тәсілдерді сенімді орындаған соң 1–2 қайталау немесе +2.5 кг қосқан әлдеқайда тиімді. Әр жаттығудан кейін жазба қалдырып отырыңыз.",
                    "How Progressive Overload Works Safely",
                    "Why gradual weight or rep increases beat ego-lifting and how tracking keeps joints safe.",
                    "Progressive overload is the main driver of strength and muscle growth. Instead of jumping 10–20 kg overnight, add 1–2 clean reps or +2.5 kg once you master all working sets with proper form. Log every workout so the AI coach can track your trend and warn against unsafe jumps.",
                    true
            );
            addArticle(
                    "Белки, жиры и углеводы: простая шпаргалка",
                    "NUTRITION",
                    "Сколько белка нужно при похудении и наборе массы и почему нельзя полностью убирать жиры.",
                    "Для набора мышц и сохранения мышечной массы на сушке ориентируйтесь на 1.8–2.1 г белка на килограмм веса тела. Жиры (0.8–1 г/кг) критически важны для гормональной системы, а углеводы дают энергию для тяжёлых тренировок. Просто записывайте съеденное в разделе «Питание» — ИИ сам разберёт состав и подскажет, чего не хватает.",
                    "Ақуыз, май және көмірсу: қарапайым нұсқаулық",
                    "Арықтау мен салмақ жинауда қанша ақуыз қажет және майды толық алып тастау неге зиян.",
                    "Бұлшықет өсіру және сақтау үшін дене салмағының әр келісіне 1.8–2.1 г ақуыз тұтыныңыз. Пайдалы майлар (0.8–1 г/кг) гормоналды жүйе үшін маңызды, ал көмірсулар жаттығуға энергия береді. Не жегеніңізді «Тамақтану» бөліміне жазыңыз — ЖИ бәрін өзі есептейді.",
                    "Protein, Fats & Carbs: Simple Cheat Sheet",
                    "How much protein you need for bulking or cutting and why dietary fats matter.",
                    "Aim for 1.8–2.1 g of protein per kg of body weight to build or preserve lean muscle. Healthy fats (0.8–1 g/kg) support hormone health, while carbs fuel intense training. Log your meals freely in the Nutrition tab — AI automatically computes macros for you.",
                    true
            );
            addArticle(
                    "Выгодная белковая корзина студента",
                    "PROMO",
                    "Подборка доступных источников белка в супермаркетах: творог, яйца, куриная грудка и чечевица.",
                    "Правильное питание не обязано быть дорогим. Базовая корзина: творог 5% (часто бывает по акции в Магнуме и других сетях), яйца категории С1, куриное филе, гречка и сезонные овощи. Такой набор закрывает 100% дневной нормы БЖУ при минимальном бюджете.",
                    "Студентке арналған тиімді ақуыз себеті",
                    "Супермаркеттердегі қолжетімді ақуыз көздері: сүзбе, жұмыртқа, тауық төс еті және жасымық.",
                    "Дұрыс тамақтану қымбат болуы шарт емес. Негізгі себет: 5% сүзбе (Магнум және басқа желілерде жиі жеңілдікпен болады), жұмыртқа, тауық филесі, қарақұмық және көкөністер. Бұл жиынтық минималды бюджетпен күндік АМК нормасын 100% жабады.",
                    "Budget-Friendly Student Protein Basket",
                    "Affordable high-protein staples at supermarkets: cottage cheese, eggs, chicken breast & lentils.",
                    "Eating well does not have to break the bank. Core staples: 5% cottage cheese (often on sale at Magnum and local supermarkets), eggs, chicken breast, buckwheat, and seasonal veggies. This combination hits 100% of your daily protein target on a student budget.",
                    true
            );
        } else {
            // Migrate seed articles in existing DB if KK/EN translations are still null
            migrateSeedArticlesTranslations();
        }
    }

    private void putSettingIfMissing(Map<String, String> existing, String key, String value) throws SQLException {
        if (!existing.containsKey(key) || existing.get(key) == null || existing.get(key).trim().isEmpty()) {
            upsertSetting(key, value);
        }
    }

    private void migrateSeedArticlesTranslations() {
        try (Connection c = getConnection()) {
            try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE articles SET title_kk=?, summary_kk=?, content_kk=?, title_en=?, summary_en=?, content_en=? " +
                            "WHERE title LIKE '%прогрессия%' AND (title_kk IS NULL OR title_kk='')")) {
                ps.setString(1, "Жарақатсыз жүктемені арттыру ережесі");
                ps.setString(2, "Салмақ пен қайталау санын біртіндеп көбейту неге маңызды.");
                ps.setString(3, "Жүктеме прогрессиясы — бұлшықет пен күш өсуінің басты қозғалтқышы. Апта сайын штангаға бірден 10–20 кг қосуға тырыспаңыз: таза техникамен 1–2 қайталау немесе +2.5 кг қосқан әлдеқайда тиімді.");
                ps.setString(4, "How Progressive Overload Works Safely");
                ps.setString(5, "Why gradual weight or rep increases beat ego-lifting and protect joints.");
                ps.setString(6, "Progressive overload is the main driver of strength and muscle growth. Instead of jumping 10–20 kg overnight, add 1–2 clean reps or +2.5 kg once you master all working sets with proper form.");
                ps.executeUpdate();
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE articles SET title_kk=?, summary_kk=?, content_kk=?, title_en=?, summary_en=?, content_en=? " +
                            "WHERE title LIKE '%Белки, жиры%' AND (title_kk IS NULL OR title_kk='')")) {
                ps.setString(1, "Ақуыз, май және көмірсу: қарапайым нұсқаулық");
                ps.setString(2, "Арықтау мен салмақ жинауда қанша ақуыз қажет және майды алып тастау неге зиян.");
                ps.setString(3, "Бұлшықет өсіру және сақтау үшін дене салмағының әр келісіне 1.8–2.1 г ақуыз тұтыныңыз. Пайдалы майлар (0.8–1 г/кг) гормоналды жүйе үшін маңызды, ал көмірсулар энергия береді.");
                ps.setString(4, "Protein, Fats & Carbs: Simple Cheat Sheet");
                ps.setString(5, "How much protein you need for bulking or cutting and why dietary fats matter.");
                ps.setString(6, "Aim for 1.8–2.1 g of protein per kg of body weight to build or preserve lean muscle. Healthy fats (0.8–1 g/kg) support hormones, while carbs fuel intense training.");
                ps.executeUpdate();
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE articles SET title_kk=?, summary_kk=?, content_kk=?, title_en=?, summary_en=?, content_en=? " +
                            "WHERE title LIKE '%белковая корзина%' AND (title_kk IS NULL OR title_kk='')")) {
                ps.setString(1, "Студентке арналған тиімді ақуыз себеті");
                ps.setString(2, "Супермаркеттердегі қолжетімді ақуыз көздері: сүзбе, жұмыртқа, тауық еті.");
                ps.setString(3, "Дұрыс тамақтану қымбат болуы шарт емес. Негізгі себет: 5% сүзбе (Магнумда жиі жеңілдікпен болады), жұмыртқа, тауық филесі, қарақұмық және көкөністер.");
                ps.setString(4, "Budget-Friendly Student Protein Basket");
                ps.setString(5, "Affordable high-protein staples: cottage cheese, eggs, chicken breast & lentils.");
                ps.setString(6, "Eating well does not have to be expensive. Core staples: 5% cottage cheese (often on sale at Magnum), eggs, chicken breast, buckwheat, and seasonal veggies.");
                ps.executeUpdate();
            }
        } catch (SQLException ignored) {}
    }

    public int countRows(String table) throws SQLException {
        try (Connection c = getConnection();
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + table)) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }

    // ==================== USERS & SESSIONS ====================

    public long createUser(String username, String rawPassword, String fullName, String role,
                           String goal, String gender, int age, double heightCm, double weightKg,
                           String activityLevel, int workoutsPerWeek) throws SQLException {
        String cleanUser = username.trim().toLowerCase();
        String hash = AuthService.hashPassword(cleanUser, rawPassword);
        String sql = "INSERT INTO users (username, password_hash, full_name, role, goal, gender, age, height_cm, weight_kg, activity_level, workouts_per_week) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        try (Connection c = getConnection();
             PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, cleanUser);
            ps.setString(2, hash);
            ps.setString(3, fullName.trim());
            ps.setString(4, role);
            ps.setString(5, goal);
            ps.setString(6, gender);
            ps.setInt(7, age);
            ps.setDouble(8, heightCm);
            ps.setDouble(9, weightKg);
            ps.setString(10, activityLevel);
            ps.setInt(11, workoutsPerWeek);
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                return rs.next() ? rs.getLong(1) : -1;
            }
        }
    }

    public Map<String, Object> findUserByUsername(String username) throws SQLException {
        String sql = "SELECT * FROM users WHERE username = ?";
        try (Connection c = getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, username.trim().toLowerCase());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) return mapUser(rs, true);
            }
        }
        return null;
    }

    public Map<String, Object> findUserById(long id) throws SQLException {
        String sql = "SELECT * FROM users WHERE id = ?";
        try (Connection c = getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) return mapUser(rs, false);
            }
        }
        return null;
    }

    public String createSession(long userId) throws SQLException {
        String token = AuthService.generateToken();
        String sql = "INSERT INTO sessions (token, user_id) VALUES (?, ?)";
        try (Connection c = getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, token);
            ps.setLong(2, userId);
            ps.executeUpdate();
        }
        return token;
    }

    public Map<String, Object> findUserByToken(String token) throws SQLException {
        if (token == null || token.trim().isEmpty()) return null;
        String sql = "SELECT u.* FROM sessions s JOIN users u ON s.user_id = u.id WHERE s.token = ?";
        try (Connection c = getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, token.trim());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) return mapUser(rs, false);
            }
        }
        return null;
    }

    public void deleteSession(String token) throws SQLException {
        if (token == null) return;
        try (Connection c = getConnection();
             PreparedStatement ps = c.prepareStatement("DELETE FROM sessions WHERE token = ?")) {
            ps.setString(1, token);
            ps.executeUpdate();
        }
    }

    public void updateUserProfile(long userId, String fullName, String goal, String gender,
                                  int age, double heightCm, double weightKg, String activityLevel, int workoutsPerWeek) throws SQLException {
        String sql = "UPDATE users SET full_name=?, goal=?, gender=?, age=?, height_cm=?, weight_kg=?, activity_level=?, workouts_per_week=? WHERE id=?";
        try (Connection c = getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, fullName);
            ps.setString(2, goal);
            ps.setString(3, gender);
            ps.setInt(4, age);
            ps.setDouble(5, heightCm);
            ps.setDouble(6, weightKg);
            ps.setString(7, activityLevel);
            ps.setInt(8, workoutsPerWeek);
            ps.setLong(9, userId);
            ps.executeUpdate();
        }
    }

    public List<Map<String, Object>> listAllUsers() throws SQLException {
        List<Map<String, Object>> list = new ArrayList<Map<String, Object>>();
        String sql = "SELECT u.*, " +
                "(SELECT COUNT(*) FROM workouts w WHERE w.user_id = u.id) AS workout_count, " +
                "(SELECT COUNT(*) FROM meals m WHERE m.user_id = u.id) AS meal_count " +
                "FROM users u ORDER BY u.created_at DESC";
        try (Connection c = getConnection();
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                Map<String, Object> u = mapUser(rs, false);
                u.put("workoutCount", rs.getInt("workout_count"));
                u.put("mealCount", rs.getInt("meal_count"));
                list.add(u);
            }
        }
        return list;
    }

    public void updateUserRole(long userId, String role) throws SQLException {
        try (Connection c = getConnection();
             PreparedStatement ps = c.prepareStatement("UPDATE users SET role=? WHERE id=?")) {
            ps.setString(1, role);
            ps.setLong(2, userId);
            ps.executeUpdate();
        }
    }

    public void deleteUser(long userId) throws SQLException {
        try (Connection c = getConnection();
             PreparedStatement ps = c.prepareStatement("DELETE FROM users WHERE id=?")) {
            ps.setLong(1, userId);
            ps.executeUpdate();
        }
    }

    private Map<String, Object> mapUser(ResultSet rs, boolean includeHash) throws SQLException {
        Map<String, Object> u = new LinkedHashMap<String, Object>();
        u.put("id", rs.getLong("id"));
        u.put("username", rs.getString("username"));
        if (includeHash) u.put("passwordHash", rs.getString("password_hash"));
        u.put("fullName", rs.getString("full_name"));
        u.put("role", rs.getString("role"));
        u.put("goal", rs.getString("goal"));
        u.put("gender", rs.getString("gender"));
        u.put("age", rs.getInt("age"));
        u.put("heightCm", rs.getDouble("height_cm"));
        u.put("weightKg", rs.getDouble("weight_kg"));
        u.put("activityLevel", rs.getString("activity_level"));
        u.put("workoutsPerWeek", rs.getInt("workouts_per_week"));
        Timestamp ts = rs.getTimestamp("created_at");
        u.put("createdAt", ts != null ? ts.toString().substring(0, 16) : "");
        return u;
    }

    // ==================== WORKOUTS ====================

    public long addWorkout(long userId, String date, String title, String notes,
                           int durationMin, String feeling, String aiFeedback) throws SQLException {
        String sql = "INSERT INTO workouts (user_id, workout_date, title, notes, duration_min, feeling, ai_feedback) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?)";
        try (Connection c = getConnection();
             PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, userId);
            ps.setString(2, date);
            ps.setString(3, title);
            ps.setString(4, notes);
            ps.setInt(5, durationMin);
            ps.setString(6, feeling);
            ps.setString(7, aiFeedback);
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                return rs.next() ? rs.getLong(1) : -1;
            }
        }
    }

    public void updateWorkout(long id, long userId, String date, String title, String notes,
                              int durationMin, String feeling, String aiFeedback) throws SQLException {
        String sql = "UPDATE workouts SET workout_date=?, title=?, notes=?, duration_min=?, feeling=?, ai_feedback=? WHERE id=? AND user_id=?";
        try (Connection c = getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, date);
            ps.setString(2, title);
            ps.setString(3, notes);
            ps.setInt(4, durationMin);
            ps.setString(5, feeling);
            ps.setString(6, aiFeedback);
            ps.setLong(7, id);
            ps.setLong(8, userId);
            ps.executeUpdate();
        }
    }

    public void deleteWorkout(long id, long userId) throws SQLException {
        try (Connection c = getConnection();
             PreparedStatement ps = c.prepareStatement("DELETE FROM workouts WHERE id=? AND user_id=?")) {
            ps.setLong(1, id);
            ps.setLong(2, userId);
            ps.executeUpdate();
        }
    }

    public List<Map<String, Object>> listWorkouts(long userId) throws SQLException {
        List<Map<String, Object>> list = new ArrayList<Map<String, Object>>();
        String sql = "SELECT * FROM workouts WHERE user_id=? ORDER BY workout_date DESC, id DESC";
        try (Connection c = getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> w = new LinkedHashMap<String, Object>();
                    w.put("id", rs.getLong("id"));
                    w.put("workoutDate", rs.getString("workout_date"));
                    w.put("title", rs.getString("title"));
                    w.put("notes", rs.getString("notes"));
                    w.put("durationMin", rs.getInt("duration_min"));
                    w.put("feeling", rs.getString("feeling"));
                    w.put("aiFeedback", rs.getString("ai_feedback"));
                    list.add(w);
                }
            }
        }
        return list;
    }

    // ==================== MEALS ====================

    public long addMeal(long userId, String date, String mealType, String description,
                        double calories, double protein, double fat, double carbs, String aiNote) throws SQLException {
        String sql = "INSERT INTO meals (user_id, meal_date, meal_type, description, calories, protein, fat, carbs, ai_note) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)";
        try (Connection c = getConnection();
             PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, userId);
            ps.setString(2, date);
            ps.setString(3, mealType);
            ps.setString(4, description);
            ps.setDouble(5, calories);
            ps.setDouble(6, protein);
            ps.setDouble(7, fat);
            ps.setDouble(8, carbs);
            ps.setString(9, aiNote);
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                return rs.next() ? rs.getLong(1) : -1;
            }
        }
    }

    public void deleteMeal(long id, long userId) throws SQLException {
        try (Connection c = getConnection();
             PreparedStatement ps = c.prepareStatement("DELETE FROM meals WHERE id=? AND user_id=?")) {
            ps.setLong(1, id);
            ps.setLong(2, userId);
            ps.executeUpdate();
        }
    }

    public List<Map<String, Object>> listMeals(long userId, String dateFilter) throws SQLException {
        List<Map<String, Object>> list = new ArrayList<Map<String, Object>>();
        String sql = (dateFilter != null && !dateFilter.isEmpty())
                ? "SELECT * FROM meals WHERE user_id=? AND meal_date=? ORDER BY id DESC"
                : "SELECT * FROM meals WHERE user_id=? ORDER BY meal_date DESC, id DESC LIMIT 60";
        try (Connection c = getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, userId);
            if (dateFilter != null && !dateFilter.isEmpty()) {
                ps.setString(2, dateFilter);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<String, Object>();
                    m.put("id", rs.getLong("id"));
                    m.put("mealDate", rs.getString("meal_date"));
                    m.put("mealType", rs.getString("meal_type"));
                    m.put("description", rs.getString("description"));
                    m.put("calories", rs.getDouble("calories"));
                    m.put("protein", rs.getDouble("protein"));
                    m.put("fat", rs.getDouble("fat"));
                    m.put("carbs", rs.getDouble("carbs"));
                    m.put("aiNote", rs.getString("ai_note"));
                    list.add(m);
                }
            }
        }
        return list;
    }

    public List<Map<String, Object>> getCalorieHistory(long userId, int days) throws SQLException {
        List<Map<String, Object>> list = new ArrayList<Map<String, Object>>();
        String sql = "SELECT meal_date, SUM(calories) AS kcal, SUM(protein) AS prot, COUNT(*) AS cnt " +
                "FROM meals WHERE user_id=? GROUP BY meal_date ORDER BY meal_date DESC LIMIT ?";
        try (Connection c = getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, userId);
            ps.setInt(2, days);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> row = new LinkedHashMap<String, Object>();
                    row.put("date", rs.getString("meal_date"));
                    row.put("calories", Math.round(rs.getDouble("kcal")));
                    row.put("protein", Math.round(rs.getDouble("prot")));
                    row.put("mealsCount", rs.getInt("cnt"));
                    list.add(row);
                }
            }
        }
        Collections.reverse(list);
        return list;
    }

    // ==================== WEIGHT PROGRESS ====================

    public long addWeightLog(long userId, String date, double weightKg, String note) throws SQLException {
        String sql = "INSERT INTO weight_logs (user_id, log_date, weight_kg, note) VALUES (?, ?, ?, ?)";
        try (Connection c = getConnection();
             PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, userId);
            ps.setString(2, date);
            ps.setDouble(3, weightKg);
            ps.setString(4, note == null ? "" : note);
            ps.executeUpdate();
            try (PreparedStatement upd = c.prepareStatement("UPDATE users SET weight_kg=? WHERE id=?")) {
                upd.setDouble(1, weightKg);
                upd.setLong(2, userId);
                upd.executeUpdate();
            }
            try (ResultSet rs = ps.getGeneratedKeys()) {
                return rs.next() ? rs.getLong(1) : -1;
            }
        }
    }

    public void deleteWeightLog(long id, long userId) throws SQLException {
        try (Connection c = getConnection();
             PreparedStatement ps = c.prepareStatement("DELETE FROM weight_logs WHERE id=? AND user_id=?")) {
            ps.setLong(1, id);
            ps.setLong(2, userId);
            ps.executeUpdate();
        }
    }

    public List<Map<String, Object>> listWeightLogs(long userId) throws SQLException {
        List<Map<String, Object>> list = new ArrayList<Map<String, Object>>();
        String sql = "SELECT * FROM weight_logs WHERE user_id=? ORDER BY log_date ASC, id ASC";
        try (Connection c = getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> row = new LinkedHashMap<String, Object>();
                    row.put("id", rs.getLong("id"));
                    row.put("logDate", rs.getString("log_date"));
                    row.put("weightKg", rs.getDouble("weight_kg"));
                    row.put("note", rs.getString("note"));
                    list.add(row);
                }
            }
        }
        return list;
    }

    // ==================== AI RULES (ADMIN ONLY) ====================

    public long addAiRule(String title, String ruleType, String targetGoal, String keywords,
                          String instruction, boolean active) throws SQLException {
        String sql = "INSERT INTO ai_rules (title, rule_type, target_goal, keywords, instruction, active) VALUES (?, ?, ?, ?, ?, ?)";
        try (Connection c = getConnection();
             PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, title);
            ps.setString(2, ruleType);
            ps.setString(3, targetGoal);
            ps.setString(4, keywords == null ? "" : keywords);
            ps.setString(5, instruction);
            ps.setBoolean(6, active);
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                return rs.next() ? rs.getLong(1) : -1;
            }
        }
    }

    public void updateAiRule(long id, String title, String ruleType, String targetGoal, String keywords,
                             String instruction, boolean active) throws SQLException {
        String sql = "UPDATE ai_rules SET title=?, rule_type=?, target_goal=?, keywords=?, instruction=?, active=? WHERE id=?";
        try (Connection c = getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, title);
            ps.setString(2, ruleType);
            ps.setString(3, targetGoal);
            ps.setString(4, keywords == null ? "" : keywords);
            ps.setString(5, instruction);
            ps.setBoolean(6, active);
            ps.setLong(7, id);
            ps.executeUpdate();
        }
    }

    public void deleteAiRule(long id) throws SQLException {
        try (Connection c = getConnection();
             PreparedStatement ps = c.prepareStatement("DELETE FROM ai_rules WHERE id=?")) {
            ps.setLong(1, id);
            ps.executeUpdate();
        }
    }

    public List<Map<String, Object>> listAiRules(boolean onlyActive) throws SQLException {
        List<Map<String, Object>> list = new ArrayList<Map<String, Object>>();
        String sql = onlyActive
                ? "SELECT * FROM ai_rules WHERE active=TRUE ORDER BY id DESC"
                : "SELECT * FROM ai_rules ORDER BY id DESC";
        try (Connection c = getConnection();
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                Map<String, Object> r = new LinkedHashMap<String, Object>();
                r.put("id", rs.getLong("id"));
                r.put("title", rs.getString("title"));
                r.put("ruleType", rs.getString("rule_type"));
                r.put("targetGoal", rs.getString("target_goal"));
                r.put("keywords", rs.getString("keywords"));
                r.put("instruction", rs.getString("instruction"));
                r.put("active", rs.getBoolean("active"));
                list.add(r);
            }
        }
        return list;
    }

    // ==================== SITE SETTINGS & BANNER (ADMIN ONLY WRITE) ====================

    public void upsertSetting(String key, String value) throws SQLException {
        String sql = "MERGE INTO site_settings (setting_key, setting_value) KEY(setting_key) VALUES (?, ?)";
        try (Connection c = getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, key);
            ps.setString(2, value == null ? "" : value);
            ps.executeUpdate();
        }
    }

    public Map<String, String> getAllSettings() throws SQLException {
        Map<String, String> map = new LinkedHashMap<String, String>();
        try (Connection c = getConnection();
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT setting_key, setting_value FROM site_settings")) {
            while (rs.next()) {
                map.put(rs.getString("setting_key"), rs.getString("setting_value"));
            }
        }
        return map;
    }

    // ==================== ARTICLES (MULTILINGUAL, ADMIN ONLY WRITE) ====================

    public long addArticle(String title, String category, String summary, String content,
                           String titleKk, String summaryKk, String contentKk,
                           String titleEn, String summaryEn, String contentEn,
                           boolean published) throws SQLException {
        String sql = "INSERT INTO articles (title, category, summary, content, title_kk, summary_kk, content_kk, title_en, summary_en, content_en, published) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        try (Connection c = getConnection();
             PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, title);
            ps.setString(2, category);
            ps.setString(3, summary);
            ps.setString(4, content);
            ps.setString(5, titleKk == null ? "" : titleKk);
            ps.setString(6, summaryKk == null ? "" : summaryKk);
            ps.setString(7, contentKk == null ? "" : contentKk);
            ps.setString(8, titleEn == null ? "" : titleEn);
            ps.setString(9, summaryEn == null ? "" : summaryEn);
            ps.setString(10, contentEn == null ? "" : contentEn);
            ps.setBoolean(11, published);
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                return rs.next() ? rs.getLong(1) : -1;
            }
        }
    }

    public void updateArticle(long id, String title, String category, String summary, String content,
                              String titleKk, String summaryKk, String contentKk,
                              String titleEn, String summaryEn, String contentEn,
                              boolean published) throws SQLException {
        String sql = "UPDATE articles SET title=?, category=?, summary=?, content=?, " +
                "title_kk=?, summary_kk=?, content_kk=?, title_en=?, summary_en=?, content_en=?, published=? WHERE id=?";
        try (Connection c = getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, title);
            ps.setString(2, category);
            ps.setString(3, summary);
            ps.setString(4, content);
            ps.setString(5, titleKk == null ? "" : titleKk);
            ps.setString(6, summaryKk == null ? "" : summaryKk);
            ps.setString(7, contentKk == null ? "" : contentKk);
            ps.setString(8, titleEn == null ? "" : titleEn);
            ps.setString(9, summaryEn == null ? "" : summaryEn);
            ps.setString(10, contentEn == null ? "" : contentEn);
            ps.setBoolean(11, published);
            ps.setLong(12, id);
            ps.executeUpdate();
        }
    }

    public void deleteArticle(long id) throws SQLException {
        try (Connection c = getConnection();
             PreparedStatement ps = c.prepareStatement("DELETE FROM articles WHERE id=?")) {
            ps.setLong(1, id);
            ps.executeUpdate();
        }
    }

    public List<Map<String, Object>> listArticles(boolean onlyPublished) throws SQLException {
        List<Map<String, Object>> list = new ArrayList<Map<String, Object>>();
        String sql = onlyPublished
                ? "SELECT * FROM articles WHERE published=TRUE ORDER BY id DESC"
                : "SELECT * FROM articles ORDER BY id DESC";
        try (Connection c = getConnection();
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                Map<String, Object> a = new LinkedHashMap<String, Object>();
                a.put("id", rs.getLong("id"));
                a.put("title", rs.getString("title"));
                a.put("category", rs.getString("category"));
                a.put("summary", rs.getString("summary"));
                a.put("content", rs.getString("content"));
                a.put("titleKk", nullToEmpty(rs.getString("title_kk")));
                a.put("summaryKk", nullToEmpty(rs.getString("summary_kk")));
                a.put("contentKk", nullToEmpty(rs.getString("content_kk")));
                a.put("titleEn", nullToEmpty(rs.getString("title_en")));
                a.put("summaryEn", nullToEmpty(rs.getString("summary_en")));
                a.put("contentEn", nullToEmpty(rs.getString("content_en")));
                a.put("published", rs.getBoolean("published"));
                Timestamp ts = rs.getTimestamp("created_at");
                a.put("createdAt", ts != null ? ts.toString().substring(0, 10) : "");
                list.add(a);
            }
        }
        return list;
    }

    private String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    // ==================== AUDIT LOGS & ADMIN STATS ====================

    public void logAction(String actor, String action, String details) {
        try (Connection c = getConnection();
             PreparedStatement ps = c.prepareStatement("INSERT INTO audit_logs (actor, action, details) VALUES (?, ?, ?)")) {
            ps.setString(1, actor == null ? "guest" : actor);
            ps.setString(2, action);
            ps.setString(3, details == null ? "" : (details.length() > 380 ? details.substring(0, 380) : details));
            ps.executeUpdate();
        } catch (SQLException ignored) {
        }
    }

    public Map<String, Object> getAdminStats() throws SQLException {
        Map<String, Object> stats = new LinkedHashMap<String, Object>();
        stats.put("totalUsers", countRows("users"));
        stats.put("activeSessions", countRows("sessions"));
        stats.put("totalWorkouts", countRows("workouts"));
        stats.put("totalMeals", countRows("meals"));
        stats.put("totalWeightLogs", countRows("weight_logs"));
        stats.put("totalArticles", countRows("articles"));
        stats.put("totalAiRules", countRows("ai_rules"));
        stats.put("uptimeSeconds", getUptimeSeconds());
        stats.put("dbStatus", "ONLINE (H2 Embedded SQL)");
        stats.put("javaVersion", System.getProperty("java.version"));

        Runtime rt = Runtime.getRuntime();
        long usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);
        long maxMb = rt.maxMemory() / (1024 * 1024);
        stats.put("memoryUsedMb", usedMb);
        stats.put("memoryMaxMb", maxMb);

        Map<String, Integer> goals = new LinkedHashMap<String, Integer>();
        goals.put("BULK", 0);
        goals.put("CUT", 0);
        goals.put("RECOMP", 0);
        goals.put("MAINTAIN", 0);
        try (Connection c = getConnection();
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT goal, COUNT(*) AS cnt FROM users GROUP BY goal")) {
            while (rs.next()) {
                goals.put(rs.getString("goal"), rs.getInt("cnt"));
            }
        }
        stats.put("goalsDistribution", goals);

        List<Map<String, Object>> logs = new ArrayList<Map<String, Object>>();
        try (Connection c = getConnection();
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT * FROM audit_logs ORDER BY id DESC LIMIT 20")) {
            while (rs.next()) {
                Map<String, Object> row = new LinkedHashMap<String, Object>();
                row.put("actor", rs.getString("actor"));
                row.put("action", rs.getString("action"));
                row.put("details", rs.getString("details"));
                Timestamp ts = rs.getTimestamp("created_at");
                row.put("time", ts != null ? ts.toString().substring(0, 19) : "");
                logs.add(row);
            }
        }
        stats.put("recentLogs", logs);
        return stats;
    }
}
