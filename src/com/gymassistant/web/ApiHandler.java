package com.gymassistant.web;

import com.gymassistant.ai.FitnessAiEngine;
import com.gymassistant.db.Database;
import com.gymassistant.security.AuthService;
import com.gymassistant.util.JsonUtil;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.*;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.*;

/**
 * HTTP router for static web assets and REST API endpoints.
 */
public class ApiHandler implements HttpHandler {

    private static final String SESSION_COOKIE = "GA_SESSION";
    private final Database db;
    private final Path webRoot;

    public ApiHandler(Database db, Path webRoot) {
        this.db = db;
        this.webRoot = webRoot.toAbsolutePath().normalize();
    }

    @Override
    public void handle(HttpExchange ex) throws IOException {
        try {
            String path = ex.getRequestURI().getPath();
            if (path.startsWith("/api/")) {
                handleApi(ex, path);
            } else {
                handleStatic(ex, path);
            }
        } catch (Exception e) {
            e.printStackTrace();
            sendError(ex, 500, "Internal server error: " + e.getMessage());
        }
    }

    // ==================== API ROUTING ====================

    private void handleApi(HttpExchange ex, String path) throws Exception {
        String method = ex.getRequestMethod().toUpperCase(Locale.ROOT);
        Map<String, String> query = parseQuery(ex.getRequestURI().getRawQuery());
        String lang = query.getOrDefault("lang", "ru");

        if ("/api/public/home".equals(path) && "GET".equals(method)) {
            Map<String, Object> out = new LinkedHashMap<String, Object>();
            out.put("settings", db.getAllSettings());
            out.put("articles", db.listArticles(true));
            sendJson(ex, 200, out);
            return;
        }

        if ("/api/auth/register".equals(path) && "POST".equals(method)) {
            handleRegister(ex);
            return;
        }
        if ("/api/auth/login".equals(path) && "POST".equals(method)) {
            handleLogin(ex);
            return;
        }
        if ("/api/auth/logout".equals(path) && "POST".equals(method)) {
            String token = getSessionToken(ex);
            db.deleteSession(token);
            ex.getResponseHeaders().add("Set-Cookie", SESSION_COOKIE + "=; Path=/; Max-Age=0; HttpOnly; SameSite=Lax");
            sendJson(ex, 200, Collections.singletonMap("ok", true));
            return;
        }

        Map<String, Object> user = authenticate(ex);
        if ("/api/auth/me".equals(path) && "GET".equals(method)) {
            if (user == null) {
                sendJson(ex, 200, Collections.singletonMap("authenticated", false));
            } else {
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("authenticated", true);
                out.put("user", user);
                out.put("targets", FitnessAiEngine.calculateTargets(user));
                sendJson(ex, 200, out);
            }
            return;
        }

        // Everything below requires authentication
        if (user == null) {
            sendError(ex, 401, "Unauthorized");
            return;
        }

        long userId = ((Number) user.get("id")).longValue();
        String username = String.valueOf(user.get("username"));
        boolean isAdmin = "ADMIN".equalsIgnoreCase(String.valueOf(user.get("role")));

        // ---- User endpoints ----
        if ("/api/dashboard".equals(path) && "GET".equals(method)) {
            String today = LocalDate.now().toString();
            Map<String, Object> targets = FitnessAiEngine.calculateTargets(user);
            List<Map<String, Object>> todayMeals = db.listMeals(userId, today);
            double kcal = 0, prot = 0, fat = 0, carbs = 0;
            for (Map<String, Object> m : todayMeals) {
                kcal += ((Number) m.get("calories")).doubleValue();
                prot += ((Number) m.get("protein")).doubleValue();
                fat += ((Number) m.get("fat")).doubleValue();
                carbs += ((Number) m.get("carbs")).doubleValue();
            }
            Map<String, Object> todaySummary = new LinkedHashMap<String, Object>();
            todaySummary.put("calories", Math.round(kcal));
            todaySummary.put("protein", Math.round(prot));
            todaySummary.put("fat", Math.round(fat));
            todaySummary.put("carbs", Math.round(carbs));

            List<Map<String, Object>> workouts = db.listWorkouts(userId);
            List<Map<String, Object>> weights = db.listWeightLogs(userId);
            List<Map<String, Object>> activeRules = db.listAiRules(true);

            Map<String, Object> out = new LinkedHashMap<String, Object>();
            out.put("user", user);
            out.put("targets", targets);
            out.put("todaySummary", todaySummary);
            out.put("workoutsCount", workouts.size());
            out.put("recentWorkouts", workouts.size() > 3 ? workouts.subList(0, 3) : workouts);
            out.put("weightLogs", weights);
            out.put("calorieHistory", db.getCalorieHistory(userId, 7));
            out.put("aiCoachTip", FitnessAiEngine.generateDashboardTip(user, workouts.size(), kcal, targets, weights, activeRules, lang));
            out.put("settings", db.getAllSettings());
            out.put("articles", db.listArticles(true));
            sendJson(ex, 200, out);
            return;
        }

        if ("/api/profile".equals(path) && "POST".equals(method)) {
            Map<String, Object> body = readJsonBody(ex);
            String fullName = JsonUtil.getString(body, "fullName", String.valueOf(user.get("fullName"))).trim();
            if (fullName.isEmpty()) fullName = username;
            String goal = sanitizeGoal(JsonUtil.getString(body, "goal", String.valueOf(user.get("goal"))));
            String gender = "FEMALE".equalsIgnoreCase(JsonUtil.getString(body, "gender", "MALE")) ? "FEMALE" : "MALE";
            int age = clampInt(JsonUtil.getInt(body, "age", 19), 12, 95);
            double height = clampDouble(JsonUtil.getDouble(body, "heightCm", 175), 110, 235);
            double weight = clampDouble(JsonUtil.getDouble(body, "weightKg", 72), 30, 250);
            String activity = sanitizeActivity(JsonUtil.getString(body, "activityLevel", "MODERATE"));
            int workoutsPerWeek = clampInt(JsonUtil.getInt(body, "workoutsPerWeek", 3), 0, 7);

            db.updateUserProfile(userId, fullName, goal, gender, age, height, weight, activity, workoutsPerWeek);
            db.logAction(username, "PROFILE_UPDATE", "Goal=" + goal + ", Weight=" + weight + "kg, W/wk=" + workoutsPerWeek);
            Map<String, Object> updated = db.findUserById(userId);
            Map<String, Object> out = new LinkedHashMap<String, Object>();
            out.put("user", updated);
            out.put("targets", FitnessAiEngine.calculateTargets(updated));
            sendJson(ex, 200, out);
            return;
        }

        if ("/api/workouts".equals(path) && "GET".equals(method)) {
            sendJson(ex, 200, Collections.singletonMap("workouts", db.listWorkouts(userId)));
            return;
        }

        if ("/api/workouts".equals(path) && "POST".equals(method)) {
            Map<String, Object> body = readJsonBody(ex);
            String reqLang = JsonUtil.getString(body, "lang", lang);
            long id = JsonUtil.getLong(body, "id", 0);
            String date = JsonUtil.getString(body, "workoutDate", LocalDate.now().toString()).trim();
            if (date.isEmpty()) date = LocalDate.now().toString();
            String title = JsonUtil.getString(body, "title", "").trim();
            String notes = JsonUtil.getString(body, "notes", "").trim();
            if (title.isEmpty() || notes.isEmpty()) {
                sendError(ex, 400, "Title and workout notes are required");
                return;
            }
            int duration = clampInt(JsonUtil.getInt(body, "durationMin", 60), 5, 360);
            String feeling = JsonUtil.getString(body, "feeling", "GOOD");

            List<Map<String, Object>> history = db.listWorkouts(userId);
            List<Map<String, Object>> activeRules = db.listAiRules(true);
            String systemPrompt = db.getAllSettings().getOrDefault("ai_system_prompt", "");
            Map<String, Object> ai = FitnessAiEngine.analyzeWorkout(title, notes, history, user, activeRules, systemPrompt, reqLang);
            String feedback = String.valueOf(ai.get("feedback"));

            if (id > 0) {
                db.updateWorkout(id, userId, date, title, notes, duration, feeling, feedback);
                db.logAction(username, "WORKOUT_UPDATE", title);
            } else {
                id = db.addWorkout(userId, date, title, notes, duration, feeling, feedback);
                db.logAction(username, "WORKOUT_ADD", title);
            }

            Map<String, Object> out = new LinkedHashMap<String, Object>();
            out.put("id", id);
            out.put("ai", ai);
            out.put("workouts", db.listWorkouts(userId));
            sendJson(ex, 200, out);
            return;
        }

        if ("/api/workouts".equals(path) && "DELETE".equals(method)) {
            long id = parseLong(query.get("id"), 0);
            db.deleteWorkout(id, userId);
            db.logAction(username, "WORKOUT_DELETE", "id=" + id);
            sendJson(ex, 200, Collections.singletonMap("ok", true));
            return;
        }

        if ("/api/workouts/ai-advice".equals(path) && "POST".equals(method)) {
            Map<String, Object> body = readJsonBody(ex);
            String reqLang = JsonUtil.getString(body, "lang", lang);
            String title = JsonUtil.getString(body, "title", "");
            String notes = JsonUtil.getString(body, "notes", "");
            List<Map<String, Object>> history = db.listWorkouts(userId);
            List<Map<String, Object>> activeRules = db.listAiRules(true);
            String systemPrompt = db.getAllSettings().getOrDefault("ai_system_prompt", "");
            Map<String, Object> ai = FitnessAiEngine.analyzeWorkout(title, notes, history, user, activeRules, systemPrompt, reqLang);
            sendJson(ex, 200, ai);
            return;
        }

        if ("/api/meals".equals(path) && "GET".equals(method)) {
            String date = query.getOrDefault("date", LocalDate.now().toString());
            List<Map<String, Object>> meals = db.listMeals(userId, date);
            double kcal = 0, p = 0, f = 0, c = 0;
            for (Map<String, Object> m : meals) {
                kcal += ((Number) m.get("calories")).doubleValue();
                p += ((Number) m.get("protein")).doubleValue();
                f += ((Number) m.get("fat")).doubleValue();
                c += ((Number) m.get("carbs")).doubleValue();
            }
            Map<String, Object> totals = new LinkedHashMap<String, Object>();
            totals.put("calories", Math.round(kcal));
            totals.put("protein", Math.round(p * 10.0) / 10.0);
            totals.put("fat", Math.round(f * 10.0) / 10.0);
            totals.put("carbs", Math.round(c * 10.0) / 10.0);

            Map<String, Object> out = new LinkedHashMap<String, Object>();
            out.put("date", date);
            out.put("meals", meals);
            out.put("totals", totals);
            out.put("targets", FitnessAiEngine.calculateTargets(user));
            sendJson(ex, 200, out);
            return;
        }

        if ("/api/meals".equals(path) && "POST".equals(method)) {
            Map<String, Object> body = readJsonBody(ex);
            String reqLang = JsonUtil.getString(body, "lang", lang);
            String date = JsonUtil.getString(body, "mealDate", LocalDate.now().toString()).trim();
            if (date.isEmpty()) date = LocalDate.now().toString();
            String mealType = JsonUtil.getString(body, "mealType", "LUNCH");
            String description = JsonUtil.getString(body, "description", "").trim();
            if (description.isEmpty()) {
                sendError(ex, 400, "Meal description is required");
                return;
            }

            List<Map<String, Object>> existing = db.listMeals(userId, date);
            double curKcal = 0, curProt = 0;
            for (Map<String, Object> m : existing) {
                curKcal += ((Number) m.get("calories")).doubleValue();
                curProt += ((Number) m.get("protein")).doubleValue();
            }

            List<Map<String, Object>> activeRules = db.listAiRules(true);
            String systemPrompt = db.getAllSettings().getOrDefault("ai_system_prompt", "");
            Map<String, Object> ai = FitnessAiEngine.analyzeMeal(description, user, curKcal, curProt, activeRules, systemPrompt, reqLang);

            double kcal = ((Number) ai.get("calories")).doubleValue();
            double prot = ((Number) ai.get("protein")).doubleValue();
            double fat = ((Number) ai.get("fat")).doubleValue();
            double carbs = ((Number) ai.get("carbs")).doubleValue();
            String aiNote = String.valueOf(ai.get("aiNote"));

            long id = db.addMeal(userId, date, mealType, description, kcal, prot, fat, carbs, aiNote);
            db.logAction(username, "MEAL_ADD", description + " (" + Math.round(kcal) + " kcal)");

            Map<String, Object> out = new LinkedHashMap<String, Object>();
            out.put("id", id);
            out.put("ai", ai);
            sendJson(ex, 200, out);
            return;
        }

        if ("/api/meals".equals(path) && "DELETE".equals(method)) {
            long id = parseLong(query.get("id"), 0);
            db.deleteMeal(id, userId);
            db.logAction(username, "MEAL_DELETE", "id=" + id);
            sendJson(ex, 200, Collections.singletonMap("ok", true));
            return;
        }

        if ("/api/progress".equals(path) && "GET".equals(method)) {
            Map<String, Object> out = new LinkedHashMap<String, Object>();
            out.put("weightLogs", db.listWeightLogs(userId));
            out.put("calorieHistory", db.getCalorieHistory(userId, 14));
            out.put("workouts", db.listWorkouts(userId));
            out.put("targets", FitnessAiEngine.calculateTargets(user));
            out.put("user", user);
            sendJson(ex, 200, out);
            return;
        }

        if ("/api/progress/weight".equals(path) && "POST".equals(method)) {
            Map<String, Object> body = readJsonBody(ex);
            String date = JsonUtil.getString(body, "logDate", LocalDate.now().toString()).trim();
            if (date.isEmpty()) date = LocalDate.now().toString();
            double weight = clampDouble(JsonUtil.getDouble(body, "weightKg", 0), 30, 250);
            String note = JsonUtil.getString(body, "note", "").trim();
            long id = db.addWeightLog(userId, date, weight, note);
            db.logAction(username, "WEIGHT_LOG", weight + " kg (" + date + ")");
            sendJson(ex, 200, Collections.singletonMap("id", id));
            return;
        }

        if ("/api/progress/weight".equals(path) && "DELETE".equals(method)) {
            long id = parseLong(query.get("id"), 0);
            db.deleteWeightLog(id, userId);
            sendJson(ex, 200, Collections.singletonMap("ok", true));
            return;
        }

        // ==================== ADMIN-ONLY ENDPOINTS ====================
        if (path.startsWith("/api/admin/")) {
            if (!isAdmin) {
                sendError(ex, 403, "Forbidden: Admin privileges required");
                return;
            }
            handleAdmin(ex, path, method, query, userId, username);
            return;
        }

        sendError(ex, 404, "API endpoint not found");
    }

    private void handleAdmin(HttpExchange ex, String path, String method, Map<String, String> query,
                             long adminId, String adminUsername) throws Exception {
        if ("/api/admin/overview".equals(path) && "GET".equals(method)) {
            Map<String, Object> out = new LinkedHashMap<String, Object>();
            out.put("stats", db.getAdminStats());
            out.put("users", db.listAllUsers());
            out.put("aiRules", db.listAiRules(false));
            out.put("settings", db.getAllSettings());
            out.put("articles", db.listArticles(false));
            sendJson(ex, 200, out);
            return;
        }

        if ("/api/admin/settings".equals(path) && "POST".equals(method)) {
            Map<String, Object> body = readJsonBody(ex);
            String[] allowedKeys = {
                    "banner_enabled",
                    "banner_badge", "banner_title", "banner_text", "banner_cta",
                    "banner_badge_kk", "banner_title_kk", "banner_text_kk", "banner_cta_kk",
                    "banner_badge_en", "banner_title_en", "banner_text_en", "banner_cta_en",
                    "ai_system_prompt"
            };
            for (String k : allowedKeys) {
                if (body.containsKey(k)) {
                    db.upsertSetting(k, JsonUtil.getString(body, k, ""));
                }
            }
            db.logAction(adminUsername, "ADMIN_SETTINGS", "Обновлены настройки баннера (RU/KK/EN) / системный промпт ИИ");
            sendJson(ex, 200, Collections.singletonMap("settings", db.getAllSettings()));
            return;
        }

        if ("/api/admin/ai-rules".equals(path) && "POST".equals(method)) {
            Map<String, Object> body = readJsonBody(ex);
            long id = JsonUtil.getLong(body, "id", 0);
            String title = JsonUtil.getString(body, "title", "").trim();
            String ruleType = "GUIDELINE".equalsIgnoreCase(JsonUtil.getString(body, "ruleType", "BAN")) ? "GUIDELINE" : "BAN";
            String targetGoal = sanitizeGoalAll(JsonUtil.getString(body, "targetGoal", "ALL"));
            String keywords = JsonUtil.getString(body, "keywords", "").trim();
            String instruction = JsonUtil.getString(body, "instruction", "").trim();
            boolean active = JsonUtil.getBool(body, "active", true);
            if (title.isEmpty() || instruction.isEmpty()) {
                sendError(ex, 400, "Title and instruction are required");
                return;
            }
            if (id > 0) {
                db.updateAiRule(id, title, ruleType, targetGoal, keywords, instruction, active);
                db.logAction(adminUsername, "AI_RULE_UPDATE", title);
            } else {
                id = db.addAiRule(title, ruleType, targetGoal, keywords, instruction, active);
                db.logAction(adminUsername, "AI_RULE_ADD", title + " (" + ruleType + ")");
            }
            Map<String, Object> out = new LinkedHashMap<String, Object>();
            out.put("id", id);
            out.put("aiRules", db.listAiRules(false));
            sendJson(ex, 200, out);
            return;
        }

        if ("/api/admin/ai-rules".equals(path) && "DELETE".equals(method)) {
            long id = parseLong(query.get("id"), 0);
            db.deleteAiRule(id);
            db.logAction(adminUsername, "AI_RULE_DELETE", "id=" + id);
            sendJson(ex, 200, Collections.singletonMap("ok", true));
            return;
        }

        if ("/api/admin/articles".equals(path) && "POST".equals(method)) {
            Map<String, Object> body = readJsonBody(ex);
            long id = JsonUtil.getLong(body, "id", 0);
            String title = JsonUtil.getString(body, "title", "").trim();
            String category = JsonUtil.getString(body, "category", "TRAINING").trim();
            String summary = JsonUtil.getString(body, "summary", "").trim();
            String content = JsonUtil.getString(body, "content", "").trim();
            String titleKk = JsonUtil.getString(body, "titleKk", "").trim();
            String summaryKk = JsonUtil.getString(body, "summaryKk", "").trim();
            String contentKk = JsonUtil.getString(body, "contentKk", "").trim();
            String titleEn = JsonUtil.getString(body, "titleEn", "").trim();
            String summaryEn = JsonUtil.getString(body, "summaryEn", "").trim();
            String contentEn = JsonUtil.getString(body, "contentEn", "").trim();
            boolean published = JsonUtil.getBool(body, "published", true);
            if (title.isEmpty() || content.isEmpty()) {
                sendError(ex, 400, "Article title and content are required");
                return;
            }
            if (summary.isEmpty()) {
                summary = content.length() > 140 ? content.substring(0, 140) + "..." : content;
            }
            if (id > 0) {
                db.updateArticle(id, title, category, summary, content, titleKk, summaryKk, contentKk, titleEn, summaryEn, contentEn, published);
                db.logAction(adminUsername, "ARTICLE_UPDATE", title);
            } else {
                id = db.addArticle(title, category, summary, content, titleKk, summaryKk, contentKk, titleEn, summaryEn, contentEn, published);
                db.logAction(adminUsername, "ARTICLE_ADD", title);
            }
            Map<String, Object> out = new LinkedHashMap<String, Object>();
            out.put("id", id);
            out.put("articles", db.listArticles(false));
            sendJson(ex, 200, out);
            return;
        }

        if ("/api/admin/articles".equals(path) && "DELETE".equals(method)) {
            long id = parseLong(query.get("id"), 0);
            db.deleteArticle(id);
            db.logAction(adminUsername, "ARTICLE_DELETE", "id=" + id);
            sendJson(ex, 200, Collections.singletonMap("ok", true));
            return;
        }

        if ("/api/admin/users/role".equals(path) && "POST".equals(method)) {
            Map<String, Object> body = readJsonBody(ex);
            long targetId = JsonUtil.getLong(body, "userId", 0);
            String newRole = "ADMIN".equalsIgnoreCase(JsonUtil.getString(body, "role", "USER")) ? "ADMIN" : "USER";
            if (targetId == adminId && !"ADMIN".equals(newRole)) {
                sendError(ex, 400, "Cannot remove your own admin role");
                return;
            }
            db.updateUserRole(targetId, newRole);
            db.logAction(adminUsername, "USER_ROLE", "userId=" + targetId + " -> " + newRole);
            sendJson(ex, 200, Collections.singletonMap("ok", true));
            return;
        }

        if ("/api/admin/users".equals(path) && "DELETE".equals(method)) {
            long targetId = parseLong(query.get("id"), 0);
            if (targetId == adminId) {
                sendError(ex, 400, "Cannot delete your own account");
                return;
            }
            db.deleteUser(targetId);
            db.logAction(adminUsername, "USER_DELETE", "userId=" + targetId);
            sendJson(ex, 200, Collections.singletonMap("ok", true));
            return;
        }

        sendError(ex, 404, "Admin endpoint not found");
    }

    // ==================== AUTH HANDLERS ====================

    private void handleRegister(HttpExchange ex) throws Exception {
        Map<String, Object> body = readJsonBody(ex);
        String username = JsonUtil.getString(body, "username", "").trim().toLowerCase(Locale.ROOT);
        String password = JsonUtil.getString(body, "password", "");
        String fullName = JsonUtil.getString(body, "fullName", "").trim();
        String goal = sanitizeGoal(JsonUtil.getString(body, "goal", "MAINTAIN"));
        String gender = "FEMALE".equalsIgnoreCase(JsonUtil.getString(body, "gender", "MALE")) ? "FEMALE" : "MALE";
        int age = clampInt(JsonUtil.getInt(body, "age", 19), 12, 95);
        double height = clampDouble(JsonUtil.getDouble(body, "heightCm", 175), 110, 235);
        double weight = clampDouble(JsonUtil.getDouble(body, "weightKg", 70), 30, 250);
        String activity = sanitizeActivity(JsonUtil.getString(body, "activityLevel", "MODERATE"));
        int workoutsPerWeek = clampInt(JsonUtil.getInt(body, "workoutsPerWeek", 3), 0, 7);

        String reqLang = JsonUtil.getString(body, "lang", "ru");
        if (username.isEmpty() || username.length() > 60) {
            sendError(ex, 400, msg(reqLang, "Введите логин (от 1 до 60 символов)", "Логинді енгізіңіз (1–60 таңба)", "Please enter a username (1–60 chars)"));
            return;
        }
        if (password.length() < 4) {
            sendError(ex, 400, msg(reqLang, "Пароль должен быть не короче 4 символов", "Құпиясөз кемінде 4 таңба болуы керек", "Password must be at least 4 characters"));
            return;
        }
        if (fullName.isEmpty()) fullName = username;
        if (db.findUserByUsername(username) != null) {
            sendError(ex, 409, msg(reqLang, "Этот логин уже занят — выберите другой", "Бұл логин бос емес — басқасын таңдаңыз", "This username is already taken"));
            return;
        }

        long userId = db.createUser(username, password, fullName, "USER", goal, gender, age, height, weight, activity, workoutsPerWeek);
        db.addWeightLog(userId, LocalDate.now().toString(), weight, "Initial weight");
        String token = db.createSession(userId);
        db.logAction(username, "REGISTER", "Goal=" + goal);

        ex.getResponseHeaders().add("Set-Cookie", SESSION_COOKIE + "=" + token + "; Path=/; HttpOnly; SameSite=Lax");
        Map<String, Object> user = db.findUserById(userId);
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("user", user);
        out.put("targets", FitnessAiEngine.calculateTargets(user));
        sendJson(ex, 200, out);
    }

    private void handleLogin(HttpExchange ex) throws Exception {
        Map<String, Object> body = readJsonBody(ex);
        String reqLang = JsonUtil.getString(body, "lang", "ru");
        String username = JsonUtil.getString(body, "username", "").trim().toLowerCase(Locale.ROOT);
        String password = JsonUtil.getString(body, "password", "");

        Map<String, Object> record = db.findUserByUsername(username);
        if (record == null || !AuthService.verifyPassword(username, password, String.valueOf(record.get("passwordHash")))) {
            sendError(ex, 401, msg(reqLang, "Неверный логин или пароль", "Логин немесе құпиясөз қате", "Invalid username or password"));
            return;
        }
        long userId = ((Number) record.get("id")).longValue();
        String token = db.createSession(userId);
        db.logAction(username, "LOGIN", "role=" + record.get("role"));

        ex.getResponseHeaders().add("Set-Cookie", SESSION_COOKIE + "=" + token + "; Path=/; HttpOnly; SameSite=Lax");
        Map<String, Object> safeUser = db.findUserById(userId);
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("user", safeUser);
        out.put("targets", FitnessAiEngine.calculateTargets(safeUser));
        sendJson(ex, 200, out);
    }

    private Map<String, Object> authenticate(HttpExchange ex) throws Exception {
        String token = getSessionToken(ex);
        return db.findUserByToken(token);
    }

    private String getSessionToken(HttpExchange ex) {
        List<String> cookies = ex.getRequestHeaders().get("Cookie");
        if (cookies == null) return null;
        for (String header : cookies) {
            for (String part : header.split(";")) {
                String trimmed = part.trim();
                if (trimmed.startsWith(SESSION_COOKIE + "=")) {
                    return trimmed.substring((SESSION_COOKIE + "=").length());
                }
            }
        }
        return null;
    }

    // ==================== STATIC FILES ====================

    private void handleStatic(HttpExchange ex, String reqPath) throws IOException {
        if ("/".equals(reqPath) || reqPath.isEmpty()) {
            reqPath = "/index.html";
        }
        Path target = webRoot.resolve(reqPath.substring(1)).normalize();
        if (!target.startsWith(webRoot) || !Files.exists(target) || Files.isDirectory(target)) {
            target = webRoot.resolve("index.html");
        }
        byte[] data = Files.readAllBytes(target);
        ex.getResponseHeaders().set("Content-Type", contentType(target.toString()));
        ex.getResponseHeaders().set("Cache-Control", "no-cache");
        ex.sendResponseHeaders(200, data.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(data);
        }
    }

    private String contentType(String filename) {
        String f = filename.toLowerCase(Locale.ROOT);
        if (f.endsWith(".html")) return "text/html; charset=utf-8";
        if (f.endsWith(".css"))  return "text/css; charset=utf-8";
        if (f.endsWith(".js"))   return "application/javascript; charset=utf-8";
        if (f.endsWith(".svg"))  return "image/svg+xml";
        if (f.endsWith(".png"))  return "image/png";
        if (f.endsWith(".json")) return "application/json; charset=utf-8";
        return "application/octet-stream";
    }

    // ==================== UTILS ====================

    private Map<String, Object> readJsonBody(HttpExchange ex) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (InputStream is = ex.getRequestBody()) {
            byte[] buf = new byte[4096];
            int r;
            while ((r = is.read(buf)) != -1) {
                baos.write(buf, 0, r);
            }
        }
        String raw = new String(baos.toByteArray(), StandardCharsets.UTF_8);
        return JsonUtil.parseObject(raw);
    }

    private void sendJson(HttpExchange ex, int status, Object obj) throws IOException {
        byte[] bytes = JsonUtil.toJson(obj).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private void sendError(HttpExchange ex, int status, String message) throws IOException {
        sendJson(ex, status, Collections.singletonMap("error", message));
    }

    private Map<String, String> parseQuery(String raw) {
        Map<String, String> map = new LinkedHashMap<String, String>();
        if (raw == null || raw.isEmpty()) return map;
        for (String pair : raw.split("&")) {
            int idx = pair.indexOf('=');
            try {
                if (idx > 0) {
                    map.put(URLDecoder.decode(pair.substring(0, idx), "UTF-8"),
                            URLDecoder.decode(pair.substring(idx + 1), "UTF-8"));
                }
            } catch (Exception ignored) {}
        }
        return map;
    }

    private String sanitizeGoal(String g) {
        if ("BULK".equalsIgnoreCase(g)) return "BULK";
        if ("CUT".equalsIgnoreCase(g)) return "CUT";
        if ("RECOMP".equalsIgnoreCase(g)) return "RECOMP";
        return "MAINTAIN";
    }

    private String sanitizeGoalAll(String g) {
        if ("BULK".equalsIgnoreCase(g)) return "BULK";
        if ("CUT".equalsIgnoreCase(g)) return "CUT";
        if ("RECOMP".equalsIgnoreCase(g)) return "RECOMP";
        if ("MAINTAIN".equalsIgnoreCase(g)) return "MAINTAIN";
        return "ALL";
    }

    private String sanitizeActivity(String a) {
        if ("SEDENTARY".equalsIgnoreCase(a)) return "SEDENTARY";
        if ("LIGHT".equalsIgnoreCase(a)) return "LIGHT";
        if ("ACTIVE".equalsIgnoreCase(a)) return "ACTIVE";
        if ("VERY_ACTIVE".equalsIgnoreCase(a)) return "VERY_ACTIVE";
        return "MODERATE";
    }

    private int clampInt(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    private double clampDouble(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }

    private long parseLong(String s, long def) {
        if (s == null) return def;
        try { return Long.parseLong(s.trim()); } catch (Exception e) { return def; }
    }

    private String msg(String lang, String ru, String kk, String en) {
        if ("kk".equals(lang)) return kk;
        if ("en".equals(lang)) return en;
        return ru;
    }
}
