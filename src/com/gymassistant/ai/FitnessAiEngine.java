package com.gymassistant.ai;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Built-in local AI Fitness & Nutrition Coach for GymAssistant.
 * Features:
 *  - Mifflin-St Jeor calorie & macro calculator
 *  - Free-text multilingual food parser (RU/KK/EN + Kazakh cuisine)
 *  - Realistic workout coach: parses weights/sets/reps (e.g. "жим лёжа 100 на 30", "4x8 65кг"),
 *    detects unsafe/unrealistic loads, compares with past workouts in DB, checks recovery,
 *    applies admin system prompt & bans, and prescribes concrete next-session exercises with target weights.
 */
public class FitnessAiEngine {

    private static class FoodItem {
        final String nameRu, nameKk, nameEn;
        final double kcal, protein, fat, carbs, defaultGrams, unitGrams;
        final String[] keywords;

        FoodItem(String nameRu, String nameKk, String nameEn,
                 double kcal, double protein, double fat, double carbs,
                 double defaultGrams, double unitGrams, String... keywords) {
            this.nameRu = nameRu; this.nameKk = nameKk; this.nameEn = nameEn;
            this.kcal = kcal; this.protein = protein; this.fat = fat; this.carbs = carbs;
            this.defaultGrams = defaultGrams; this.unitGrams = unitGrams;
            this.keywords = keywords;
        }

        String label(String lang) {
            if ("kk".equals(lang)) return nameKk;
            if ("en".equals(lang)) return nameEn;
            return nameRu;
        }
    }

    private static class Exercise {
        final String group;
        final String nameRu, nameKk, nameEn;
        final String bulkSets, cutSets, maintainSets;
        final double bwFactor; // suggested safe working weight ratio vs body weight (0 = bodyweight)
        final String cueRu, cueKk, cueEn;

        Exercise(String group, String nameRu, String nameKk, String nameEn,
                 String bulkSets, String cutSets, String maintainSets,
                 double bwFactor, String cueRu, String cueKk, String cueEn) {
            this.group = group;
            this.nameRu = nameRu; this.nameKk = nameKk; this.nameEn = nameEn;
            this.bulkSets = bulkSets; this.cutSets = cutSets; this.maintainSets = maintainSets;
            this.bwFactor = bwFactor;
            this.cueRu = cueRu; this.cueKk = cueKk; this.cueEn = cueEn;
        }

        String label(String lang) {
            if ("kk".equals(lang)) return nameKk;
            if ("en".equals(lang)) return nameEn;
            return nameRu;
        }

        String cue(String lang) {
            if ("kk".equals(lang)) return cueKk;
            if ("en".equals(lang)) return cueEn;
            return cueRu;
        }

        String setsForGoal(String goal) {
            if ("BULK".equals(goal)) return bulkSets;
            if ("CUT".equals(goal)) return cutSets;
            if ("RECOMP".equals(goal)) return "CARDIO".equals(group) ? "15–20 min" : bulkSets;
            return maintainSets;
        }

        String weightHint(double bodyWeight, String goal, String lang) {
            if (bwFactor <= 0.01) {
                return t(lang, "собственный вес", "өз салмағыңыз", "bodyweight");
            }
            double mult = "CUT".equals(goal) ? 0.85 : ("BULK".equals(goal) ? 1.0 : ("RECOMP".equals(goal) ? 0.95 : 0.9));
            long suggested = Math.max(5, Math.round((bodyWeight * bwFactor * mult) / 2.5) * 5 / 2);
            long low = Math.max(5, Math.round((bodyWeight * bwFactor * mult * 0.85) / 2.5) * 5 / 2);
            long high = Math.max(low + 2, suggested);
            return t(lang, "ориентир ~" + low + "–" + high + " кг",
                    "шамамен ~" + low + "–" + high + " кг",
                    "target ~" + low + "–" + high + " kg");
        }
    }

    private static class LiftEntry {
        final String rawLine;
        final double weightKg; // 0 if unspecified
        final int sets;        // 0 if unspecified
        final int reps;        // 0 if unspecified

        LiftEntry(String rawLine, double weightKg, int sets, int reps) {
            this.rawLine = rawLine;
            this.weightKg = weightKg;
            this.sets = sets;
            this.reps = reps;
        }
    }

    private static final List<FoodItem> FOODS = new ArrayList<FoodItem>();
    private static final List<Exercise> EXERCISES = new ArrayList<Exercise>();

    // Food parsing patterns
    private static final Pattern GRAM_PATTERN = Pattern.compile("(\\d+(?:[.,]\\d+)?)\\s*(г|гр|грамм|граммов|g|gr|мл|ml)\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern KG_PATTERN = Pattern.compile("(\\d+(?:[.,]\\d+)?)\\s*(кг|kg|л|l)\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern COUNT_PATTERN = Pattern.compile("(^|\\s)(\\d+(?:[.,]\\d+)?)\\s*(шт|штук|штуки|кусок|куска|порц|стакан|ложк|pcs|pc|x)?(\\s|$)", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    // Workout load parsing patterns
    private static final Pattern WEIGHT_ON_REPS = Pattern.compile("(\\d+(?:[.,]\\d+)?)\\s*(?:кг|kg)?\\s*(?:на|по|for|x|х|\\*)\\s*(\\d+)", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern SETS_X_REPS = Pattern.compile("\\b(\\d{1,2})\\s*[xх\\*]\\s*(\\d{1,3})\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern WEIGHT_EXPLICIT = Pattern.compile("(\\d+(?:[.,]\\d+)?)\\s*(?:кг|kg)\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern REPS_EXPLICIT = Pattern.compile("(\\d{1,3})\\s*(?:раз|повтор|рет|reps?)\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    static {
        // Proteins & meat
        addFood("Куриная грудка", "Тауық төс еті", "Chicken breast", 165, 31.0, 3.6, 0.0, 180, 180,
                "курин", "куриц", "грудк", "филе", "тауық", "chicken", "breast");
        addFood("Индейка", "Күркетауық еті", "Turkey", 155, 29.0, 3.5, 0.0, 180, 180,
                "индейк", "күркетауық", "turkey");
        addFood("Говядина", "Сиыр еті", "Beef", 215, 26.0, 12.0, 0.0, 180, 180,
                "говядин", "стейк", "сиыр ет", "beef", "steak");
        addFood("Конина", "Жылқы еті", "Horse meat", 187, 21.0, 10.5, 0.0, 180, 180,
                "конин", "жылқы", "horse");
        addFood("Казы", "Қазы", "Kazy", 380, 18.0, 34.0, 0.0, 100, 50,
                "казы", "қазы", "kazy");
        addFood("Баранина", "Қой еті", "Lamb", 245, 22.0, 17.0, 0.0, 180, 180,
                "баранин", "қой ет", "lamb");
        addFood("Свинина", "Шошқа еті", "Pork", 260, 22.0, 19.0, 0.0, 180, 180,
                "свинин", "pork");
        addFood("Котлета", "Котлет", "Meat patty", 230, 16.0, 14.0, 10.0, 110, 95,
                "котлет", "patty", "meatball");
        addFood("Лосось / сёмга", "Лосось / ақсерке", "Salmon", 208, 20.4, 13.4, 0.0, 150, 150,
                "лосос", "семг", "сёмг", "форел", "salmon", "trout");
        addFood("Тунец", "Тунец балығы", "Tuna", 130, 28.0, 1.5, 0.0, 150, 150,
                "тунец", "тунца", "tuna");
        addFood("Рыба белая", "Ақ балық", "White fish", 115, 21.0, 3.0, 0.0, 170, 170,
                "рыб", "треск", "минтай", "балық", "fish", "cod");
        addFood("Креветки", "Асшаян", "Shrimp", 99, 24.0, 0.3, 0.2, 150, 150,
                "кревет", "shrimp", "prawn");
        addFood("Яйца", "Жұмыртқа", "Eggs", 155, 12.7, 11.0, 1.1, 110, 55,
                "яйц", "яич", "жұмыртқа", "egg");
        addFood("Омлет", "Омлет", "Omelette", 165, 11.5, 12.2, 2.5, 180, 180,
                "омлет", "omelet", "omelette");
        addFood("Протеиновый коктейль", "Протеин коктейлі", "Protein shake", 380, 78.0, 5.0, 7.0, 30, 30,
                "протеин", "сывороточ", "whey", "protein");

        // Dairy
        addFood("Творог 5%", "Сүзбе 5%", "Cottage cheese 5%", 121, 17.2, 5.0, 1.8, 200, 200,
                "творог", "сүзбе", "cottage");
        addFood("Греческий йогурт", "Грек йогурты", "Greek yogurt", 73, 10.0, 2.0, 4.0, 170, 150,
                "греческий йогурт", "йогурт", "yogurt", "yoghurt");
        addFood("Кефир", "Айран / кефир", "Kefir", 50, 3.0, 2.5, 4.0, 250, 250,
                "кефир", "айран", "ряженк", "kefir", "ayran");
        addFood("Кумыс", "Қымыз", "Kumis", 52, 2.2, 1.9, 5.2, 250, 250,
                "кумыс", "қымыз", "шубат", "kumis");
        addFood("Молоко", "Сүт", "Milk", 54, 3.0, 2.5, 4.8, 250, 250,
                "молок", "сүт", "milk");
        addFood("Сыр", "Ірімшік", "Cheese", 350, 25.0, 27.0, 1.0, 40, 30,
                "сыр", "моцарел", "пармезан", "ірімшік", "cheese");
        addFood("Сметана", "Қаймақ", "Sour cream", 180, 2.8, 15.0, 3.5, 40, 25,
                "сметан", "қаймақ", "sour cream");

        // Grains & carbs
        addFood("Гречка (варёная)", "Қарақұмық", "Buckwheat (cooked)", 110, 4.2, 1.1, 21.3, 180, 180,
                "гречк", "гречн", "қарақұмық", "buckwheat");
        addFood("Рис (варёный)", "Күріш", "Rice (cooked)", 130, 2.7, 0.3, 28.0, 180, 180,
                "рис", "күріш", "rice");
        addFood("Овсянка", "Сұлы ботқасы", "Oatmeal", 345, 12.0, 6.2, 60.0, 80, 80,
                "овсян", "геркулес", "сұлы", "oat", "porridge");
        addFood("Макароны (варёные)", "Макарон", "Pasta (cooked)", 138, 4.8, 0.9, 27.5, 180, 180,
                "макарон", "паст", "спагет", "pasta", "spaghetti", "noodle");
        addFood("Картофель", "Картоп", "Potato", 85, 2.0, 0.4, 18.0, 200, 120,
                "картош", "картоф", "пюре", "картоп", "potato");
        addFood("Картофель фри", "Фри картобы", "French fries", 312, 3.4, 15.0, 41.0, 150, 150,
                "фри", "fries");
        addFood("Хлеб", "Нан", "Bread", 245, 8.5, 2.5, 46.0, 60, 30,
                "хлеб", "батон", "тост", "нан", "bread", "toast");
        addFood("Лаваш", "Лаваш", "Lavash flatbread", 240, 8.0, 1.2, 48.0, 80, 80,
                "лаваш", "лепешк", "тортиль", "lavash", "tortilla");
        addFood("Чечевица / фасоль", "Жасымық / үрмебұршақ", "Lentils / beans", 120, 9.0, 0.6, 20.0, 180, 180,
                "чечевиц", "фасол", "нут", "горох", "жасымық", "lentil", "bean");

        // Local & composite meals
        addFood("Бешбармак", "Бешбармақ", "Beshbarmak", 195, 14.0, 9.5, 14.0, 350, 350,
                "бешбармак", "бешбармақ", "беш", "ет асу", "beshbarmak");
        addFood("Плов", "Палау", "Plov", 210, 9.0, 9.8, 22.0, 300, 300,
                "плов", "палау", "plov", "pilaf");
        addFood("Лагман", "Лағман", "Lagman", 145, 7.5, 5.5, 16.5, 350, 350,
                "лагман", "лағман", "lagman");
        addFood("Манты", "Мәнті", "Manti", 225, 10.5, 10.0, 23.0, 250, 75,
                "мант", "мәнті", "manti");
        addFood("Самса", "Самса", "Samsa", 310, 10.0, 16.0, 32.0, 130, 120,
                "самс", "samsa");
        addFood("Баурсак", "Бауырсақ", "Baursak", 340, 7.5, 14.0, 46.0, 100, 35,
                "баурсак", "бауырсақ", "baursak");
        addFood("Шаурма / донер", "Дөнер / шаурма", "Doner / shawarma", 235, 12.0, 10.5, 23.0, 320, 320,
                "шаурм", "донер", "дөнер", "шаверм", "shawarma", "doner", "kebab");
        addFood("Бургер", "Бургер", "Burger", 265, 14.0, 13.0, 24.0, 220, 220,
                "бургер", "гамбургер", "чизбургер", "burger");
        addFood("Пицца", "Пицца", "Pizza", 266, 11.0, 10.0, 33.0, 200, 100,
                "пицц", "pizza");
        addFood("Суп / борщ", "Сорпа / борщ", "Soup / borscht", 65, 3.8, 2.5, 6.8, 300, 300,
                "суп", "борщ", "сорпа", "soup", "borscht");
        addFood("Овощной салат", "Көкөніс салаты", "Vegetable salad", 68, 1.6, 4.5, 5.2, 180, 180,
                "салат", "овощ", "огур", "помид", "көкөніс", "salad", "veggie", "cucumber", "tomato");

        // Fruits, nuts & snacks
        addFood("Банан", "Банан", "Banana", 89, 1.1, 0.3, 22.8, 120, 120, "банан", "banana");
        addFood("Яблоко", "Алма", "Apple", 52, 0.3, 0.2, 13.8, 160, 160, "яблок", "алма", "apple");
        addFood("Апельсин / мандарин", "Апельсин", "Orange", 47, 0.9, 0.1, 11.8, 150, 150, "апельсин", "мандарин", "orange");
        addFood("Авокадо", "Авокадо", "Avocado", 160, 2.0, 14.7, 8.5, 100, 150, "авокадо", "avocado");
        addFood("Ягоды", "Жидек", "Berries", 45, 0.8, 0.3, 10.0, 120, 120, "ягод", "клубник", "малин", "черник", "жидек", "berry", "berries");
        addFood("Орехи", "Жаңғақ", "Nuts", 610, 18.0, 54.0, 16.0, 30, 30, "орех", "миндал", "фундук", "кешью", "арахис", "жаңғақ", "nut", "almond", "peanut");
        addFood("Шоколад", "Шоколад", "Chocolate", 540, 6.5, 32.0, 55.0, 40, 40, "шоколад", "сникерс", "батончик", "chocolate", "snickers");
        addFood("Печенье / выпечка", "Печенье / тәтті", "Cookies / pastry", 430, 6.5, 18.0, 61.0, 60, 25, "печень", "булоч", "торт", "пирож", "круассан", "тәтті", "cookie", "cake", "pastry");
        addFood("Мёд", "Бал", "Honey", 304, 0.3, 0.0, 82.0, 20, 15, "мед", "мёд", "бал", "honey");

        // Drinks
        addFood("Кофе латте / капучино", "Латте / капучино", "Latte / cappuccino", 48, 2.4, 2.0, 5.0, 300, 300, "латте", "капучин", "раф", "кофе с молок", "latte", "cappuccino");
        addFood("Кофе чёрный", "Қара кофе", "Black coffee", 2, 0.1, 0.0, 0.0, 200, 200, "кофе", "американо", "эспрессо", "coffee", "americano");
        addFood("Чай с сахаром", "Қантты шай", "Sweet tea", 28, 0.0, 0.0, 7.0, 250, 250, "чай с сахар", "сладкий чай", "sweet tea");
        addFood("Чай без сахара", "Шай", "Tea", 1, 0.0, 0.0, 0.2, 250, 250, "чай", "шай", "tea");
        addFood("Сладкая газировка / сок", "Шырын / кола", "Soda / juice", 44, 0.0, 0.0, 11.0, 330, 330, "кола", "фанта", "спрайт", "сок", "газировк", "энергетик", "шырын", "cola", "soda", "juice");

        // Exercise catalog with realistic body-weight ratios & technique cues
        EXERCISES.add(new Exercise("CHEST", "Жим штанги лёжа на горизонтальной скамье", "Горизонталды орындықта штанга сығу", "Barbell Flat Bench Press",
                "4×6–8", "3×12–15", "3×10", 0.75,
                "лопатки сведены, пауза внизу, без отбива от груди", "жауырынды жинап, кеудеден серпімей орындаңыз", "retract shoulder blades, controlled touch without bouncing"));
        EXERCISES.add(new Exercise("CHEST", "Жим гантелей на наклонной скамье 30°", "30° көлбеу орындықта гантель сығу", "Incline Dumbbell Press (30°)",
                "4×8–10", "3×12–15", "3×10–12", 0.50,
                "угол скамьи 30°, акцент на верх груди", "орындық бұрышы 30°, жоғарғы кеудеге екпін", "30° incline, controlled eccentric"));
        EXERCISES.add(new Exercise("CHEST", "Отжимания на брусьях с акцентом на грудь", "Қос сырықта кеудеге итерілу", "Chest-Focused Parallel Bar Dips",
                "3×8–10", "3×12–15", "3×10", 0.0,
                "лёгкий наклон корпуса вперёд, локти не разводить резко", "денені сәл алға еңкейтіңіз", "slight forward lean, protect shoulders"));

        EXERCISES.add(new Exercise("BACK", "Подтягивания средним/широким хватом", "Турникке тартылу", "Pull-Ups (or Lat Pulldown)",
                "4×6–10", "3×12", "3×8–10", 0.0,
                "тяните грудь к перекладине, сводите лопатки", "кеудені турникке тартып, жауырынды жинаңыз", "drive elbows down, chest to bar"));
        EXERCISES.add(new Exercise("BACK", "Тяга штанги или гантели в наклоне", "Еңкейіп штанга / гантель тарту", "Bent-Over Barbell / Dumbbell Row",
                "4×8–10", "3×12–15", "3×10–12", 0.65,
                "спина строго ровная, тяга к поясу", "белді түзу ұстап, белге қарай тартыңыз", "neutral spine, pull toward waist"));
        EXERCISES.add(new Exercise("BACK", "Горизонтальная тяга блока к поясу", "Төменгі блокты белге тарту", "Seated Cable Row",
                "3×10–12", "3×15", "3×12", 0.60,
                "без раскачки поясницей, фиксация 1 сек", "белмен шайқалмай, 1 сек ұстап тұрыңыз", "no lower-back swinging, 1s squeeze"));

        EXERCISES.add(new Exercise("LEGS", "Приседания со штангой или гантелями", "Штангамен / гантельмен отырып-тұру", "Barbell / Goblet Squats",
                "4×6–8", "4×12–15", "3×10–12", 0.90,
                "колени по направлению носков, ровная спина", "тізе аяқ ұшы бағытымен, арқа түзу", "knees track toes, braced core"));
        EXERCISES.add(new Exercise("LEGS", "Румынская тяга на заднюю поверхность бедра", "Румын тартылысы (сан артқы бұлшықеті)", "Romanian Deadlift (RDL)",
                "4×8–10", "3×12–15", "3×10–12", 0.80,
                "таз назад, штанга скользит вдоль ног", "жамбасты артқа тартып, штанганы аяққа жақын ұстаңыз", "hinge hips back, bar close to shins"));
        EXERCISES.add(new Exercise("LEGS", "Болгарские выпады с гантелями", "Гантельмен болгарлық адымдау", "Bulgarian Split Squats",
                "3×8–10", "3×12–15", "3×10", 0.35,
                "плавно вниз, опора на всю стопу передней ноги", "алдыңғы табанға тіреліп, баяу отырыңыз", "controlled descent, drive through mid-foot"));

        EXERCISES.add(new Exercise("SHOULDERS", "Армейский жим стоя (перед собой)", "Тұрып штанга/гантельді алдынан жоғары сығу", "Overhead Dumbbell/Barbell Press (Front)",
                "4×6–8", "3×12", "3×10", 0.45,
                "напряжённый пресс, без сильного прогиба в пояснице", "престі қатайтып, белді шамадан тыс иімеңіз", "brace abs, avoid lower-back arch"));
        EXERCISES.add(new Exercise("SHOULDERS", "Махи гантелями в стороны на среднюю дельту", "Гантельді жан-жаққа көтеру", "Dumbbell Lateral Raises",
                "4×12–15", "4×15–20", "3×15", 0.20,
                "лёгкий вес без читинга, подъём до уровня плеч", "серпіліссіз, иық деңгейіне дейін көтеріңіз", "light weight, no swinging, raise to shoulder level"));
        EXERCISES.add(new Exercise("SHOULDERS", "Тяга каната к лицу (Face Pull)", "Арқанды бетке тарту (Face Pull)", "Cable Face Pulls",
                "3×12–15", "3×15", "3×15", 0.25,
                "укрепляет плечи и улучшает осанку", "иық буынын нығайтады және мүсінді түзейді", "protects shoulder joints and improves posture"));

        EXERCISES.add(new Exercise("ARMS", "Подъём гантелей на бицепс с супинацией", "Бицепске гантель көтеру", "Dumbbell Bicep Curls",
                "3×8–10", "3×12–15", "3×12", 0.28,
                "локти прижаты к корпусу, без раскачки", "шынтақты денеге жақын ұстаңыз", "keep elbows pinned, no momentum"));
        EXERCISES.add(new Exercise("ARMS", "Разгибания рук на блоке с канатом (трицепс)", "Трицепске блокты жазу", "Triceps Rope Pushdowns",
                "3×10–12", "3×12–15", "3×12", 0.32,
                "полное разгибание в нижней точке", "төменгі нүктеде қолды толық жазыңыз", "full lockout at bottom, elbows steady"));

        EXERCISES.add(new Exercise("CORE", "Планка с подкрученным тазом", "Планка (кор бұлшықеті)", "Forearm Plank",
                "3×45–60s", "3×60s", "3×45s", 0.0,
                "тело в одной линии, поясница не провисает", "дене бір сызықта, бел салбырамасын", "straight line head-to-heels"));
        EXERCISES.add(new Exercise("CORE", "Подъём ног в висе / скручивания", "Аяқты жоғары көтеру / пресс", "Hanging Leg Raises / Crunches",
                "3×12–15", "4×15–20", "3×15", 0.0,
                "контролируемое опускание без раскачки", "шайқалмай, баяу түсіріңіз", "slow lowering, no swinging"));

        EXERCISES.add(new Exercise("CARDIO", "Быстрая ходьба в горку (уклон 8–10%)", "Еңісте жылдам жүру (пульс 125–140)", "Incline Brisk Walking",
                "15 min", "30 min", "20 min", 0.0,
                "пульс 125–140 уд/мин, бережёт колени", "пульс 125–140, тізеге қауіпсіз", "heart rate 125–140 bpm, joint-friendly"));
        EXERCISES.add(new Exercise("CARDIO", "Интервальный велотренажёр / эллипс", "Велотренажер / эллипс", "Interval Cycling / Elliptical",
                "12 min", "25 min", "15–20 min", 0.0,
                "1 мин бодро / 2 мин спокойно", "1 мин жылдам / 2 мин баяу", "1 min brisk / 2 min easy"));
    }

    private static void addFood(String ru, String kk, String en,
                                double kcal, double p, double f, double c,
                                double defG, double unitG, String... keys) {
        FOODS.add(new FoodItem(ru, kk, en, kcal, p, f, c, defG, unitG, keys));
    }

    // ==================== 1. NUTRITION TARGETS ====================

    public static Map<String, Object> calculateTargets(Map<String, Object> user) {
        String gender = String.valueOf(user.getOrDefault("gender", "MALE"));
        String goal = String.valueOf(user.getOrDefault("goal", "MAINTAIN"));
        String activity = String.valueOf(user.getOrDefault("activityLevel", "MODERATE"));
        int workoutsPerWeek = ((Number) user.getOrDefault("workoutsPerWeek", 3)).intValue();
        int age = ((Number) user.getOrDefault("age", 19)).intValue();
        double height = ((Number) user.getOrDefault("heightCm", 175.0)).doubleValue();
        double weight = ((Number) user.getOrDefault("weightKg", 72.0)).doubleValue();

        double bmr = "FEMALE".equalsIgnoreCase(gender)
                ? (10.0 * weight + 6.25 * height - 5.0 * age - 161.0)
                : (10.0 * weight + 6.25 * height - 5.0 * age + 5.0);

        // Daily lifestyle activity + weekly gym sessions
        double dailyBase = 1.42;
        if ("SEDENTARY".equals(activity)) dailyBase = 1.20;
        else if ("LIGHT".equals(activity)) dailyBase = 1.30;
        else if ("ACTIVE".equals(activity)) dailyBase = 1.55;
        else if ("VERY_ACTIVE".equals(activity)) dailyBase = 1.68;

        double factor = Math.min(1.98, dailyBase + Math.max(0, Math.min(7, workoutsPerWeek)) * 0.045);

        double tdee = bmr * factor;
        double targetKcal = tdee;
        double proteinPerKg = 1.7;
        double fatPerKg = 0.95;

        if ("BULK".equals(goal)) {
            targetKcal = tdee * 1.13;
            proteinPerKg = 2.0;
            fatPerKg = 1.0;
        } else if ("CUT".equals(goal)) {
            targetKcal = Math.max("FEMALE".equalsIgnoreCase(gender) ? 1300 : 1600, tdee * 0.82);
            proteinPerKg = 2.1;
            fatPerKg = 0.85;
        } else if ("RECOMP".equals(goal)) {
            // Body recomposition: slight deficit (-8%) + high protein (2.2 g/kg) to burn fat & build muscle
            targetKcal = Math.max("FEMALE".equalsIgnoreCase(gender) ? 1400 : 1750, tdee * 0.92);
            proteinPerKg = 2.2;
            fatPerKg = 0.9;
        }

        double protein = Math.round(weight * proteinPerKg);
        double fat = Math.round(weight * fatPerKg);
        double remainingKcal = Math.max(200, targetKcal - (protein * 4.0 + fat * 9.0));
        double carbs = Math.round(remainingKcal / 4.0);

        double totalMacroKcal = Math.max(1.0, protein * 4.0 + fat * 9.0 + carbs * 4.0);
        long pPct = Math.round((protein * 4.0 / totalMacroKcal) * 100.0);
        long fPct = Math.round((fat * 9.0 / totalMacroKcal) * 100.0);
        long cPct = Math.max(0, 100 - pPct - fPct);
        String bjuRatio = pPct + "% / " + fPct + "% / " + cPct + "%";

        double heightM = height / 100.0;
        double bmi = heightM > 0 ? Math.round((weight / (heightM * heightM)) * 10.0) / 10.0 : 22.0;
        double waterLiters = Math.round((weight * 0.033) * 10.0) / 10.0;

        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("bmr", Math.round(bmr));
        out.put("tdee", Math.round(tdee));
        out.put("calories", Math.round(targetKcal));
        out.put("protein", Math.round(protein));
        out.put("fat", Math.round(fat));
        out.put("carbs", Math.round(carbs));
        out.put("bjuRatio", bjuRatio);
        out.put("bmi", bmi);
        out.put("waterLiters", waterLiters);
        return out;
    }

    // ==================== 2. AI MEAL PARSER & ADVISOR ====================

    public static Map<String, Object> analyzeMeal(String description,
                                                  Map<String, Object> user,
                                                  double alreadyCalories,
                                                  double alreadyProtein,
                                                  List<Map<String, Object>> activeRules,
                                                  String systemPrompt,
                                                  String lang) {
        String text = description == null ? "" : description.trim();
        String goal = String.valueOf(user.getOrDefault("goal", "MAINTAIN"));
        Map<String, Object> targets = calculateTargets(user);

        String[] parts = text.split("[,;+\\n]|\\s+и\\s+|\\s+және\\s+|\\s+and\\s+");
        double totalKcal = 0, totalP = 0, totalF = 0, totalC = 0;
        List<String> recognized = new ArrayList<String>();
        List<String> unknown = new ArrayList<String>();

        for (String rawPart : parts) {
            String part = rawPart.trim();
            if (part.isEmpty()) continue;
            String lower = part.toLowerCase(Locale.ROOT);

            FoodItem matched = findBestFood(lower);
            if (matched != null) {
                double grams = extractGrams(lower, matched);
                double mult = grams / 100.0;
                totalKcal += matched.kcal * mult;
                totalP += matched.protein * mult;
                totalF += matched.fat * mult;
                totalC += matched.carbs * mult;
                recognized.add(matched.label(lang) + " (" + Math.round(grams) + "g)");
            } else {
                double estGrams = extractFallbackGrams(lower);
                double mult = estGrams / 100.0;
                totalKcal += 160 * mult;
                totalP += 8.0 * mult;
                totalF += 6.5 * mult;
                totalC += 17.0 * mult;
                unknown.add(part + " (~" + Math.round(estGrams) + "g)");
            }
        }

        if (recognized.isEmpty() && unknown.isEmpty()) {
            totalKcal = 250; totalP = 12; totalF = 9; totalC = 30;
        }

        totalKcal = Math.round(totalKcal);
        totalP = Math.round(totalP * 10.0) / 10.0;
        totalF = Math.round(totalF * 10.0) / 10.0;
        totalC = Math.round(totalC * 10.0) / 10.0;

        StringBuilder note = new StringBuilder();
        if (!recognized.isEmpty()) {
            note.append(t(lang, "ИИ распознал: ", "ЖИ анықтады: ", "AI recognized: "))
                .append(String.join(", ", recognized)).append(". ");
        }
        if (!unknown.isEmpty()) {
            note.append(t(lang, "Приблизительная оценка для: ", "Шамамен бағаланды: ", "Estimated for: "))
                .append(String.join(", ", unknown)).append(". ");
        }

        List<String> ruleWarnings = collectTriggeredBans(text, goal, activeRules);
        for (String warn : ruleWarnings) {
            note.append("\n⚠ ").append(t(lang, "Правило эксперта: ", "Сарапшы ережесі: ", "Expert rule: ")).append(warn);
        }

        double newTotalKcal = alreadyCalories + totalKcal;
        double newTotalProt = alreadyProtein + totalP;
        double targetKcal = ((Number) targets.get("calories")).doubleValue();
        double targetProt = ((Number) targets.get("protein")).doubleValue();
        double kcalLeft = Math.round(targetKcal - newTotalKcal);
        double protLeft = Math.round(targetProt - newTotalProt);

        note.append("\n");
        if (kcalLeft > 200) {
            note.append(t(lang,
                    "До дневной нормы осталось ещё ~" + (long) kcalLeft + " ккал",
                    "Күндік нормаға әлі ~" + (long) kcalLeft + " ккал қалды",
                    "Remaining for today: ~" + (long) kcalLeft + " kcal"));
            if (protLeft > 25) {
                note.append(t(lang,
                        " и ~" + (long) protLeft + " г белка (подойдут творог, куриная грудка, яйца или рыба).",
                        " және ~" + (long) protLeft + " г ақуыз (сүзбе, тауық төс еті, жұмыртқа немесе балық қосыңыз).",
                        " and ~" + (long) protLeft + " g protein (try cottage cheese, chicken breast, eggs or fish)."));
            } else {
                note.append(t(lang,
                        ". Белок идёт отлично!",
                        ". Ақуыз деңгейі өте жақсы!",
                        ". Protein intake is on track!"));
            }
        } else if (kcalLeft >= -180) {
            note.append(t(lang,
                    "Вы практически идеально попали в дневную норму калорий для вашей цели!",
                    "Сіз мақсатыңызға арналған күндік калория нормасына дәл жеттіңіз!",
                    "You are right on target with your daily calorie goal!"));
        } else {
            note.append(t(lang,
                    "Дневная норма превышена на ~" + (long) Math.abs(kcalLeft) + " ккал. Завтра можно чуть сократить простые углеводы или добавить 20 минут ходьбы.",
                    "Күндік нормадан ~" + (long) Math.abs(kcalLeft) + " ккал асып кетті. Ертең қарапайым көмірсуды азайтып, 20 минут серуен қосыңыз.",
                    "Daily target exceeded by ~" + (long) Math.abs(kcalLeft) + " kcal. Consider lighter carbs tomorrow or a 20-min walk."));
        }

        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("calories", totalKcal);
        result.put("protein", totalP);
        result.put("fat", totalF);
        result.put("carbs", totalC);
        result.put("aiNote", note.toString().trim());
        result.put("warnings", ruleWarnings);
        return result;
    }

    private static FoodItem findBestFood(String lower) {
        FoodItem best = null;
        int bestLen = 0;
        for (FoodItem f : FOODS) {
            for (String kw : f.keywords) {
                if (lower.contains(kw) && kw.length() > bestLen) {
                    best = f;
                    bestLen = kw.length();
                }
            }
        }
        return best;
    }

    private static double extractGrams(String lower, FoodItem item) {
        Matcher mKg = KG_PATTERN.matcher(lower);
        if (mKg.find()) {
            double v = parseNum(mKg.group(1));
            if (v > 0 && v < 10) return v * 1000.0;
        }
        Matcher mG = GRAM_PATTERN.matcher(lower);
        if (mG.find()) {
            double v = parseNum(mG.group(1));
            if (v > 0 && v <= 5000) return v;
        }
        Matcher mCnt = COUNT_PATTERN.matcher(lower);
        if (mCnt.find()) {
            double v = parseNum(mCnt.group(2));
            if (v > 0 && v <= 20) return v * item.unitGrams;
            if (v > 20 && v <= 2000) return v;
        }
        return item.defaultGrams;
    }

    private static double extractFallbackGrams(String lower) {
        Matcher mG = GRAM_PATTERN.matcher(lower);
        if (mG.find()) {
            double v = parseNum(mG.group(1));
            if (v > 0 && v <= 3000) return v;
        }
        return 150.0;
    }

    private static double parseNum(String s) {
        try { return Double.parseDouble(s.replace(',', '.')); }
        catch (Exception e) { return 0; }
    }

    // ==================== 3. REALISTIC AI WORKOUT COACH ====================

    private static List<LiftEntry> parseLiftEntries(String text) {
        List<LiftEntry> entries = new ArrayList<LiftEntry>();
        if (text == null || text.trim().isEmpty()) return entries;
        String[] lines = text.split("[\\n,;]+");
        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty()) continue;

            double weight = 0;
            int sets = 0;
            int reps = 0;

            // Check explicit "kg" weight first (e.g. "жим лёжа 4x8 65 кг")
            Matcher mw = WEIGHT_EXPLICIT.matcher(line);
            if (mw.find()) {
                weight = parseNum(mw.group(1));
            }

            // Check "sets x reps" or "weight x reps" (e.g. "4x8" vs "100x30")
            Matcher msx = SETS_X_REPS.matcher(line);
            if (msx.find()) {
                int a = (int) Math.round(parseNum(msx.group(1)));
                int b = (int) Math.round(parseNum(msx.group(2)));
                if (a >= 25 && weight == 0) {
                    // e.g. "100x30" means 100 kg for 30 reps!
                    weight = a;
                    reps = b;
                } else {
                    sets = a;
                    reps = b;
                }
            }

            // Check "100 на 30", "100 по 12", "100 for 30"
            Matcher mon = WEIGHT_ON_REPS.matcher(line);
            if (mon.find()) {
                double a = parseNum(mon.group(1));
                int b = (int) Math.round(parseNum(mon.group(2)));
                if (a >= 15 && weight == 0) {
                    weight = a;
                    reps = b;
                } else if (a > 0 && a < 15 && sets == 0) {
                    sets = (int) Math.round(a);
                    reps = b;
                } else if (weight > 0 && reps == 0) {
                    reps = b;
                }
            }

            // Check explicit reps ("30 раз", "25 reps")
            if (reps == 0) {
                Matcher mr = REPS_EXPLICIT.matcher(line);
                if (mr.find()) reps = (int) Math.round(parseNum(mr.group(1)));
            }

            if (weight > 0 || sets > 0 || reps > 0) {
                entries.add(new LiftEntry(line, weight, sets, reps));
            }
        }
        return entries;
    }

    public static Map<String, Object> analyzeWorkout(String title,
                                                     String notes,
                                                     List<Map<String, Object>> history,
                                                     Map<String, Object> user,
                                                     List<Map<String, Object>> activeRules,
                                                     String systemPrompt,
                                                     String lang) {
        String goal = String.valueOf(user.getOrDefault("goal", "MAINTAIN"));
        double bodyWeight = ((Number) user.getOrDefault("weightKg", 72.0)).doubleValue();
        String userName = String.valueOf(user.getOrDefault("fullName", ""));
        String combinedCurrent = ((title == null ? "" : title) + "\n" + (notes == null ? "" : notes));

        Set<String> currentGroups = detectMuscleGroups(combinedCurrent);
        List<LiftEntry> currentLifts = parseLiftEntries(notes);

        // Compute max weight from past workouts in DB + muscle frequency
        Map<String, Integer> recentFreq = new LinkedHashMap<String, Integer>();
        String[] allGroups = {"CHEST", "BACK", "LEGS", "SHOULDERS", "ARMS", "CORE", "CARDIO"};
        for (String g : allGroups) recentFreq.put(g, 0);
        for (String g : currentGroups) recentFreq.put(g, recentFreq.get(g) + 2);

        double prevMaxWeight = 0;
        Set<String> lastWorkoutGroups = new LinkedHashSet<String>();
        int historyCount = history == null ? 0 : history.size();

        if (history != null) {
            int limit = Math.min(history.size(), 6);
            for (int i = 0; i < limit; i++) {
                Map<String, Object> w = history.get(i);
                String wTitle = String.valueOf(w.getOrDefault("title", ""));
                String wNotes = String.valueOf(w.getOrDefault("notes", ""));
                Set<String> gs = detectMuscleGroups(wTitle + " " + wNotes);
                if (i == 0) lastWorkoutGroups.addAll(gs);
                for (String g : gs) recentFreq.put(g, recentFreq.get(g) + 1);
                for (LiftEntry le : parseLiftEntries(wNotes)) {
                    if (le.weightKg > prevMaxWeight) prevMaxWeight = le.weightKg;
                }
            }
        }

        // Coach warnings (safety, unrealistic loads, sudden jump vs history, overtraining, admin bans)
        List<String> coachAlerts = new ArrayList<String>();
        double curMaxWeight = 0;

        for (LiftEntry le : currentLifts) {
            if (le.weightKg > curMaxWeight) curMaxWeight = le.weightKg;

            // 1. Unrealistic / extreme weight × reps (e.g. "жим лёжа 100 на 30")
            if ((le.weightKg >= 70 && le.reps >= 20) || (le.weightKg >= bodyWeight * 1.25 && le.reps >= 15)) {
                long safeLow = Math.max(20, Math.round((bodyWeight * 0.65) / 5.0) * 5);
                long safeHigh = Math.max(safeLow + 10, Math.round((bodyWeight * 0.85) / 5.0) * 5);
                coachAlerts.add(t(lang,
                        "Запредельная и травмоопасная нагрузка («" + le.rawLine + "»): " + Math.round(le.weightKg) + " кг на " + le.reps + " повторений при твоём весе " + bodyWeight + " кг — это перегруз для суставов, связок и ЦНС! На таком объёме техника неизбежно сломается. Снизь вес до адекватного рабочего (~" + safeLow + "–" + safeHigh + " кг на 4×8–10) и работай чисто без риска травмы.",
                        "Өте ауыр әрі жарақат қаупі жоғары жүктеме («" + le.rawLine + "»): " + bodyWeight + " кг салмақпен " + Math.round(le.weightKg) + " кг-ды " + le.reps + " рет орындау буындар мен жүйке жүйесіне тым ауыр! Техника бұзылады. Салмақты қауіпсіз жұмыс деңгейіне (~" + safeLow + "–" + safeHigh + " кг, 4×8–10) түсіруді ұсынамын.",
                        "Extreme & unsafe load («" + le.rawLine + "»): " + Math.round(le.weightKg) + " kg for " + le.reps + " reps at your " + bodyWeight + " kg body weight is way too heavy and risks shoulder/elbow injury and CNS burnout! Lower to a realistic working range (~" + safeLow + "–" + safeHigh + " kg for 4×8–10) with strict form."));
            } else if (le.weightKg >= bodyWeight * 1.9) {
                coachAlerts.add(t(lang,
                        "Очень тяжёлый вес («" + le.rawLine + "» — " + Math.round(le.weightKg) + " кг, почти в 2× тяжелее твоего тела): обязательно сделай 3–4 разминочных подхода, проверь технику и работай только со страхующим!",
                        "Өте ауыр салмақ («" + le.rawLine + "» — " + Math.round(le.weightKg) + " кг, өз салмағыңыздан ~2 есе ауыр): 3–4 қыздырыну тәсілін жасап, міндетті түрде сақтандырушымен орындаңыз!",
                        "Very heavy load («" + le.rawLine + "» — " + Math.round(le.weightKg) + " kg, ~2× body weight): perform 3–4 warm-up sets and never attempt without a spotter!"));
            } else if (le.reps >= 22) {
                coachAlerts.add(t(lang,
                        "Слишком много повторений («" + le.rawLine + "» — " + le.reps + " раз): диапазон выше 20 повторений тренирует в основном выносливость и сильно утомляет. Для роста мышц держи 6–12 повторений, для рельефа — 10–15.",
                        "Қайталау саны тым көп («" + le.rawLine + "» — " + le.reps + " рет): 20-дан жоғары қайталау тек төзімділікке жұмыс істейді. Бұлшықет өсуіне 6–12, арықтауға 10–15 қайталау оңтайлы.",
                        "Too many reps («" + le.rawLine + "» — " + le.reps + " reps): 20+ reps mainly trains endurance and spikes fatigue. Stick to 6–12 reps for muscle growth or 10–15 for fat loss."));
            }

            if (le.sets >= 7) {
                coachAlerts.add(t(lang,
                        "Слишком много подходов («" + le.rawLine + "» — " + le.sets + " подх.): больше 5–6 рабочих подходов на одно упражнение дают лишнюю усталость без доп. роста. Оставь 3–4 качественных подхода.",
                        "Тәсіл саны тым көп («" + le.rawLine + "» — " + le.sets + " тәсіл): бір жаттығуға 3–4 сапалы тәсіл жеткілікті.",
                        "Excessive set volume («" + le.rawLine + "» — " + le.sets + " sets): stick to 3–4 high-quality working sets per exercise to avoid junk volume."));
            }
        }

        // 2. Compare with past workouts in DB!
        if (curMaxWeight > 0) {
            if (prevMaxWeight > 0) {
                double jumpPct = ((curMaxWeight - prevMaxWeight) / prevMaxWeight) * 100.0;
                if (jumpPct > 20.0 && (curMaxWeight - prevMaxWeight) >= 12.0) {
                    long recNext = Math.round((prevMaxWeight + 5.0) / 2.5) * 5 / 2;
                    coachAlerts.add(t(lang,
                            "С учётом прошлых тренировок (ранее твой рабочий максимум был ~" + Math.round(prevMaxWeight) + " кг) скачок сразу до " + Math.round(curMaxWeight) + " кг (+" + Math.round(jumpPct) + "%) слишком резкий! Связки не успевают адаптироваться — не советую брать такой вес сейчас. Безопасный шаг — ~" + recNext + " кг (+2.5–5 кг).",
                            "Өткен жаттығуларды ескерсек (бұрынғы жұмыс салмағы ~" + Math.round(prevMaxWeight) + " кг), бірден " + Math.round(curMaxWeight) + " кг-ға (+" + Math.round(jumpPct) + "%) секіру тым қауіпті! Байламдар үлгермейді — қауіпсіз қадам ~" + recNext + " кг (+2.5–5 кг).",
                            "Based on your previous workouts (prior max ~" + Math.round(prevMaxWeight) + " kg), jumping straight to " + Math.round(curMaxWeight) + " kg (+" + Math.round(jumpPct) + "%) is too aggressive! Tendons adapt slower than muscles — aim for ~" + recNext + " kg (+2.5–5 kg) next."));
                }
            } else if (curMaxWeight >= bodyWeight * 1.15 || curMaxWeight >= 85) {
                long starter = Math.max(25, Math.round((bodyWeight * 0.65) / 5.0) * 5);
                coachAlerts.add(t(lang,
                        "В твоей истории пока нет прошлых тренировок с такими весами — не советую сразу брать " + Math.round(curMaxWeight) + " кг! Начни с контролируемых ~" + starter + " кг, отточи технику и добавляй по 2.5–5 кг в неделю.",
                        "Тарихыңызда мұндай салмақпен жаттығулар әлі жоқ — бірден " + Math.round(curMaxWeight) + " кг алуға кеңес бермеймін! Алдымен ~" + starter + " кг-нан бастап техниканы бекітіңіз.",
                        "You have no prior logged sessions at this weight yet — I strongly advise against starting right at " + Math.round(curMaxWeight) + " kg! Start around ~" + starter + " kg with strict form and add 2.5–5 kg weekly."));
            }
        }

        // 3. Recovery check (same muscle group as immediately preceding workout)
        if (!lastWorkoutGroups.isEmpty() && !currentGroups.isEmpty()) {
            List<String> repeated = new ArrayList<String>();
            for (String g : currentGroups) {
                if (!"CARDIO".equals(g) && !"CORE".equals(g) && lastWorkoutGroups.contains(g)) {
                    repeated.add(groupLabel(g, lang));
                }
            }
            if (!repeated.isEmpty()) {
                coachAlerts.add(t(lang,
                        "Повторение нагрузки: группа «" + String.join(", ", repeated) + "» уже была в прошлой тренировке. Давай мышцам минимум 48–72 часа отдыха, иначе прогресс замедлится.",
                        "Қайталанған жүктеме: «" + String.join(", ", repeated) + "» бұлшықеттері алдыңғы жаттығуда да болған. Оларға кемі 48–72 сағат демалыс беріңіз.",
                        "Overlap alert: you trained " + String.join(", ", repeated) + " in your previous session too. Give each muscle group 48–72h to recover for optimal growth."));
            }
        }

        // 4. Admin BAN rules (active rules from DB)
        List<String> adminBans = collectTriggeredBans(combinedCurrent, goal, activeRules);
        List<String> bannedKeywords = collectBannedKeywords(goal, activeRules);
        List<String> guidelines = collectGuidelines(goal, activeRules);

        // 5. Choose concrete next-session muscle groups & exercises (filtering out admin-banned keywords)
        List<String> nextGroups = new ArrayList<String>();
        List<Map.Entry<String, Integer>> sorted = new ArrayList<Map.Entry<String, Integer>>(recentFreq.entrySet());
        Collections.sort(sorted, new Comparator<Map.Entry<String, Integer>>() {
            public int compare(Map.Entry<String, Integer> a, Map.Entry<String, Integer> b) {
                return Integer.compare(a.getValue(), b.getValue());
            }
        });
        for (Map.Entry<String, Integer> e : sorted) {
            if ("CARDIO".equals(e.getKey()) && "BULK".equals(goal)) continue;
            if (!currentGroups.contains(e.getKey()) && nextGroups.size() < 2) {
                nextGroups.add(e.getKey());
            }
        }
        if (nextGroups.isEmpty()) {
            nextGroups.add("LEGS");
            nextGroups.add("BACK");
        }
        if (("CUT".equals(goal) || "RECOMP".equals(goal)) && !nextGroups.contains("CARDIO")) {
            nextGroups.add("CARDIO");
        }

        List<String> recommendedExercises = new ArrayList<String>();
        for (String g : nextGroups) {
            int added = 0;
            for (Exercise ex : EXERCISES) {
                if (!ex.group.equals(g)) continue;
                String checkStr = (ex.nameRu + " " + ex.nameKk + " " + ex.nameEn).toLowerCase(Locale.ROOT);
                if (matchesAnyKeyword(checkStr, bannedKeywords)) continue;
                String line = ex.label(lang) + " — " + ex.setsForGoal(goal)
                        + " (" + ex.weightHint(bodyWeight, goal, lang) + "; " + ex.cue(lang) + ")";
                recommendedExercises.add(line);
                added++;
                if (added >= ("CARDIO".equals(g) ? 1 : 2)) break;
            }
        }

        // Build structured, coach-like response
        StringBuilder sb = new StringBuilder();
        String greetName = (userName != null && !userName.trim().isEmpty()) ? userName.trim() + ", " : "";

        // Header / Summary
        sb.append("🔍 ").append(t(lang, "РАЗБОР ТРЕНИРОВКИ:\n", "ЖАТТЫҒУ ТАЛДАУЫ:\n", "WORKOUT REVIEW:\n"));
        if (!currentGroups.isEmpty()) {
            List<String> groupNames = new ArrayList<String>();
            for (String g : currentGroups) groupNames.add(groupLabel(g, lang));
            sb.append(greetName).append(t(lang,
                    "вижу работу на: " + String.join(", ", groupNames) + ". ",
                    "қамтылған бұлшықеттер: " + String.join(", ", groupNames) + ". ",
                    "detected focus on: " + String.join(", ", groupNames) + ". "));
        } else {
            sb.append(greetName).append(t(lang,
                    "советую указывать упражнения с подходами и весом (например, «жим лёжа 4x8 60кг»), чтобы я точнее следил за прогрессией. ",
                    "прогресті дәл бақылау үшін жаттығуларды салмақ пен қайталау санымен жазыңыз (мысалы, «штанга сығу 4x8 60кг»). ",
                    "log exercises with sets, reps and weights (e.g., 'bench press 4x8 60kg') so I can track your progression accurately. "));
        }

        if (prevMaxWeight > 0 && curMaxWeight > 0 && curMaxWeight >= prevMaxWeight && (curMaxWeight - prevMaxWeight) <= 10 && coachAlerts.isEmpty()) {
            sb.append(t(lang,
                    "Отличная, плавная прогрессия нагрузок по сравнению с прошлыми тренировками (" + Math.round(prevMaxWeight) + " → " + Math.round(curMaxWeight) + " кг)!",
                    "Өткен жаттығулармен салыстырғанда өте жақсы, бірқалыпты прогресс (" + Math.round(prevMaxWeight) + " → " + Math.round(curMaxWeight) + " кг)!",
                    "Great, safe progressive overload compared to previous sessions (" + Math.round(prevMaxWeight) + " → " + Math.round(curMaxWeight) + " kg)!"));
        } else if (coachAlerts.isEmpty()) {
            int wpw = ((Number) user.getOrDefault("workoutsPerWeek", 3)).intValue();
            sb.append(t(lang,
                    "Нагрузка выглядит адекватно для твоей цели (" + goalLabel(goal, lang) + ", режим: " + wpw + " трен./нед, записей в базе: " + historyCount + ").",
                    "Жүктеме мақсатыңызға сай (" + goalLabel(goal, lang) + ", кесте: аптасына " + wpw + " рет, базада: " + historyCount + ").",
                    "Load looks solid for your goal (" + goalLabel(goal, lang) + ", schedule: " + wpw + "x/week, history: " + historyCount + ")."));
        }
        if ("RECOMP".equals(goal)) {
            sb.append(" ").append(t(lang,
                    "Для рекомпозиции (сбросить жир + набрать мышцы) держи силовую прогрессию в базе 6–10 повторений, добирай белок (~2.2 г/кг) и добавляй 15–20 мин кардио после силовой.",
                    "Рекомпозиция үшін (майды азайтып + бұлшықет жинау) күштік базада 6–10 қайталау, жоғары ақуыз (~2.2 г/кг) және соңында 15–20 мин кардио қосыңыз.",
                    "For body recomposition (lose fat + build muscle), keep progressive strength sets in the 6–10 rep range, hit ~2.2 g/kg protein, and finish with 15–20 min cardio."));
        }
        sb.append("\n");

        // Coach Safety Alerts
        if (!coachAlerts.isEmpty()) {
            sb.append("\n⛔ ").append(t(lang,
                    "ЗАМЕЧАНИЯ ИИ-ТРЕНЕРА (ВАЖНО ДЛЯ ЗДОРОВЬЯ):\n",
                    "ЖИ-ЖАТТЫҚТЫРУШЫ ЕСКЕРТУЛЕРІ (ДЕНСАУЛЫҚ ҮШІН МАҢЫЗДЫ):\n",
                    "AI COACH SAFETY ALERTS:\n"));
            for (String alert : coachAlerts) {
                sb.append("• ").append(alert).append("\n");
            }
        }

        // Admin BAN rules
        if (!adminBans.isEmpty()) {
            sb.append("\n⚠ ").append(t(lang,
                    "ОГРАНИЧЕНИЯ ПО ПРАВИЛАМ АДМИНИСТРАТОРА:\n",
                    "ӘКІМШІ ЕРЕЖЕЛЕРІ БОЙЫНША ШЕКТЕУЛЕР:\n",
                    "ADMIN SAFETY RESTRICTIONS:\n"));
            for (String w : adminBans) {
                sb.append("• ").append(w).append("\n");
            }
        }

        // Concrete Next Workout Exercises
        List<String> nextGroupLabels = new ArrayList<String>();
        for (String g : nextGroups) nextGroupLabels.add(groupLabel(g, lang));
        sb.append("\n🏋 ").append(t(lang,
                "ЧТО СДЕЛАТЬ НА СЛЕДУЮЩЕЙ ТРЕНИРОВКЕ (акцент: " + String.join(" + ", nextGroupLabels) + "):\n",
                "КЕЛЕСІ ЖАТТЫҒУДА НЕ ІСТЕУ КЕРЕК (басымдық: " + String.join(" + ", nextGroupLabels) + "):\n",
                "RECOMMENDED EXERCISES FOR YOUR NEXT SESSION (focus: " + String.join(" + ", nextGroupLabels) + "):\n"));
        for (int i = 0; i < recommendedExercises.size(); i++) {
            sb.append((i + 1)).append(". ").append(recommendedExercises.get(i)).append("\n");
        }

        // Admin Guidelines
        if (!guidelines.isEmpty()) {
            sb.append("\n💡 ").append(t(lang, "СОВЕТЫ ПО ВОССТАНОВЛЕНИЮ:\n",
                    "ҚАЛПЫНА КЕЛУ КЕҢЕСТЕРІ:\n",
                    "RECOVERY TIPS:\n"));
            for (String g : guidelines) {
                sb.append("• ").append(g).append("\n");
            }
        }

        List<String> allWarnings = new ArrayList<String>();
        allWarnings.addAll(coachAlerts);
        allWarnings.addAll(adminBans);

        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("feedback", sb.toString().trim());
        out.put("detectedGroups", new ArrayList<String>(currentGroups));
        out.put("nextGroups", nextGroups);
        out.put("warnings", allWarnings);
        out.put("hasDanger", !allWarnings.isEmpty());
        out.put("appliedPrompt", systemPrompt == null ? "" : systemPrompt);
        return out;
    }

    // ==================== 4. DASHBOARD SUMMARY TIP ====================

    public static String generateDashboardTip(Map<String, Object> user,
                                              int workoutsCount,
                                              double todayKcal,
                                              Map<String, Object> targets,
                                              List<Map<String, Object>> weightLogs,
                                              List<Map<String, Object>> activeRules,
                                              String lang) {
        String goal = String.valueOf(user.getOrDefault("goal", "MAINTAIN"));
        double targetKcal = ((Number) targets.get("calories")).doubleValue();
        StringBuilder tip = new StringBuilder();

        if (weightLogs != null && weightLogs.size() >= 2) {
            double first = ((Number) weightLogs.get(0).get("weightKg")).doubleValue();
            double last = ((Number) weightLogs.get(weightLogs.size() - 1).get("weightKg")).doubleValue();
            double diff = Math.round((last - first) * 10.0) / 10.0;
            String sign = diff > 0 ? "+" : "";
            tip.append(t(lang,
                    "Динамика веса: " + sign + diff + " кг (" + first + " → " + last + " кг). ",
                    "Салмақ динамикасы: " + sign + diff + " кг (" + first + " → " + last + " кг). ",
                    "Weight trend: " + sign + diff + " kg (" + first + " → " + last + " kg). "));
        }

        if (todayKcal <= 0) {
            tip.append(t(lang,
                    "Сегодня вы ещё не записали приёмы пищи — добавьте завтрак или обед, чтобы ИИ помог удержать норму " + Math.round(targetKcal) + " ккал.",
                    "Бүгін тамақтану жазбасы жоқ — " + Math.round(targetKcal) + " ккал нормасын бақылау үшін таңғы немесе түскі асыңызды қосыңыз.",
                    "No meals logged today yet — add your first meal so AI can guide you toward your " + Math.round(targetKcal) + " kcal goal."));
        } else {
            double pct = Math.round((todayKcal / targetKcal) * 100.0);
            tip.append(t(lang,
                    "Сегодня закрыто " + (long) pct + "% дневной нормы калорий. ",
                    "Бүгін күндік калория нормасының " + (long) pct + "% орындалды. ",
                    "You have reached " + (long) pct + "% of today's calorie target. "));
            if (workoutsCount == 0) {
                tip.append(t(lang,
                        "Запишите вашу первую тренировку, чтобы получить персональный план на следующий раз.",
                        "Келесі жаттығу жоспарын алу үшін алғашқы жаттығуыңызды жазыңыз.",
                        "Log your first workout note to receive a personalized next-session plan."));
            } else {
                tip.append(t(lang,
                        "Отличный темп — в дневнике уже " + workoutsCount + " трен., продолжайте фиксировать прогресс!",
                        "Тамаша қарқын — күнделікте " + workoutsCount + " жаттығу бар, нәтижеңізді жазуды жалғастырыңыз!",
                        "Great consistency — " + workoutsCount + " workouts logged so far, keep going!"));
            }
        }

        List<String> guidelines = collectGuidelines(goal, activeRules);
        if (!guidelines.isEmpty()) {
            tip.append(" ").append(guidelines.get(0));
        }
        return tip.toString();
    }

    // ==================== HELPERS ====================

    private static Set<String> detectMuscleGroups(String text) {
        Set<String> set = new LinkedHashSet<String>();
        if (text == null) return set;
        String l = text.toLowerCase(Locale.ROOT);
        if (containsAny(l, "груд", "жим лёжа", "жим лежа", "отжиман", "брусь", "кеуде", "chest", "bench", "push-up", "pushup", "fly"))
            set.add("CHEST");
        if (containsAny(l, "спин", "подтягив", "тяга", "становая", "широчайш", "арқа", "тартылу", "back", "pull-up", "pullup", "row", "deadlift", "lat"))
            set.add("BACK");
        if (containsAny(l, "ног", "присед", "выпад", "квадр", "икр", "ягодиц", "жим ног", "аяқ", "отырып", "leg", "squat", "lunge", "rdl", "calf"))
            set.add("LEGS");
        if (containsAny(l, "плеч", "дельт", "армейск", "махи", "иық", "shoulder", "delt", "overhead", "ohp", "lateral"))
            set.add("SHOULDERS");
        if (containsAny(l, "бицепс", "трицепс", "рук", "молот", "француз", "қол", "arm", "bicep", "tricep", "curl"))
            set.add("ARMS");
        if (containsAny(l, "пресс", "планк", "скручив", "кор", "іш", "abs", "core", "plank", "crunch"))
            set.add("CORE");
        if (containsAny(l, "кардио", "бег", "дорожк", "вело", "ходьб", "эллипс", "скакалк", "жүгіру", "cardio", "run", "walk", "cycling", "hiit"))
            set.add("CARDIO");
        return set;
    }

    private static boolean containsAny(String text, String... keys) {
        for (String k : keys) {
            if (text.contains(k)) return true;
        }
        return false;
    }

    private static List<String> collectTriggeredBans(String text, String goal, List<Map<String, Object>> activeRules) {
        List<String> out = new ArrayList<String>();
        if (activeRules == null || text == null) return out;
        String lower = text.toLowerCase(Locale.ROOT);
        for (Map<String, Object> r : activeRules) {
            if (!"BAN".equalsIgnoreCase(String.valueOf(r.get("ruleType")))) continue;
            String tg = String.valueOf(r.getOrDefault("targetGoal", "ALL"));
            if (!"ALL".equalsIgnoreCase(tg) && !tg.equalsIgnoreCase(goal)) continue;
            String kwRaw = String.valueOf(r.getOrDefault("keywords", ""));
            if (kwRaw.trim().isEmpty()) continue;
            for (String kw : kwRaw.split("[,;\\n]")) {
                String clean = kw.trim().toLowerCase(Locale.ROOT);
                if (!clean.isEmpty() && lower.contains(clean)) {
                    out.add(String.valueOf(r.get("title")) + ": " + String.valueOf(r.get("instruction")));
                    break;
                }
            }
        }
        return out;
    }

    private static List<String> collectBannedKeywords(String goal, List<Map<String, Object>> activeRules) {
        List<String> out = new ArrayList<String>();
        if (activeRules == null) return out;
        for (Map<String, Object> r : activeRules) {
            if (!"BAN".equalsIgnoreCase(String.valueOf(r.get("ruleType")))) continue;
            String tg = String.valueOf(r.getOrDefault("targetGoal", "ALL"));
            if (!"ALL".equalsIgnoreCase(tg) && !tg.equalsIgnoreCase(goal)) continue;
            String kwRaw = String.valueOf(r.getOrDefault("keywords", ""));
            for (String kw : kwRaw.split("[,;\\n]")) {
                String clean = kw.trim().toLowerCase(Locale.ROOT);
                if (!clean.isEmpty()) out.add(clean);
            }
        }
        return out;
    }

    private static List<String> collectGuidelines(String goal, List<Map<String, Object>> activeRules) {
        List<String> out = new ArrayList<String>();
        if (activeRules == null) return out;
        for (Map<String, Object> r : activeRules) {
            if (!"GUIDELINE".equalsIgnoreCase(String.valueOf(r.get("ruleType")))) continue;
            String tg = String.valueOf(r.getOrDefault("targetGoal", "ALL"));
            if (!"ALL".equalsIgnoreCase(tg) && !tg.equalsIgnoreCase(goal)) continue;
            out.add(String.valueOf(r.get("instruction")));
        }
        return out;
    }

    private static boolean matchesAnyKeyword(String text, List<String> kws) {
        for (String k : kws) {
            if (text.contains(k)) return true;
        }
        return false;
    }

    private static String goalLabel(String goal, String lang) {
        if ("BULK".equals(goal)) return t(lang, "Набор мышц", "Бұлшықет жинау", "Muscle Gain");
        if ("CUT".equals(goal)) return t(lang, "Похудение", "Арықтау", "Fat Loss");
        if ("RECOMP".equals(goal)) return t(lang, "Сбросить жир и набрать мышцы", "Майды азайтып, бұлшықет жинау", "Lose Fat & Build Muscle");
        return t(lang, "Поддержание формы", "Қалыпта ұстау", "Maintenance");
    }

    private static String groupLabel(String group, String lang) {
        if ("CHEST".equals(group)) return t(lang, "Грудь", "Кеуде", "Chest");
        if ("BACK".equals(group)) return t(lang, "Спина", "Арқа", "Back");
        if ("LEGS".equals(group)) return t(lang, "Ноги", "Аяқ", "Legs");
        if ("SHOULDERS".equals(group)) return t(lang, "Плечи", "Иық", "Shoulders");
        if ("ARMS".equals(group)) return t(lang, "Руки", "Қол", "Arms");
        if ("CORE".equals(group)) return t(lang, "Пресс и кор", "Пресс және кор", "Core & Abs");
        if ("CARDIO".equals(group)) return t(lang, "Кардио", "Кардио", "Cardio");
        return group;
    }

    private static String t(String lang, String ru, String kk, String en) {
        if ("kk".equals(lang)) return kk;
        if ("en".equals(lang)) return en;
        return ru;
    }
}
