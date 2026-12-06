(function () {
    "use strict";

    const state = {
        lang: localStorage.getItem("ga_lang") || "ru",
        theme: localStorage.getItem("ga_theme") || "light",
        user: null,
        targets: null,
        currentView: "dashboard",
        adminTab: "stats",
        workoutsCache: [],
        adminRulesCache: [],
        adminArticlesCache: [],
        publicArticles: [],
        lastSettings: null
    };

    const SVG_EYE_OPEN = `<svg width="19" height="19" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8z"/><circle cx="12" cy="12" r="3"/></svg>`;
    const SVG_EYE_OFF = `<svg width="19" height="19" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M17.94 17.94A10.07 10.07 0 0 1 12 20c-7 0-11-8-11-8a18.45 18.45 0 0 1 5.06-5.94M9.9 4.24A9.12 9.12 0 0 1 12 4c7 0 11 8 11 8a18.5 18.5 0 0 1-2.16 3.19m-6.72-1.07a3 3 0 1 1-4.24-4.24"/><line x1="1" y1="1" x2="23" y2="23"/></svg>`;

    // ==================== HELPERS ====================

    function t(key) {
        const dict = window.I18N[state.lang] || window.I18N.ru;
        return dict[key] || (window.I18N.ru && window.I18N.ru[key]) || key;
    }

    function esc(str) {
        return String(str == null ? "" : str)
            .replace(/&/g, "&amp;")
            .replace(/</g, "&lt;")
            .replace(/>/g, "&gt;")
            .replace(/"/g, "&quot;");
    }

    function todayISO() {
        const d = new Date();
        const pad = n => String(n).padStart(2, "0");
        return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
    }

    function toast(msg, isError) {
        document.querySelectorAll(".toast").forEach(el => el.remove());
        const el = document.createElement("div");
        el.className = "toast" + (isError ? " error" : "");
        el.textContent = msg;
        document.body.appendChild(el);
        setTimeout(() => el.remove(), 3500);
    }

    async function api(url, options) {
        const opts = Object.assign({ headers: { "Content-Type": "application/json" } }, options || {});
        const res = await fetch(url, opts);
        const data = await res.json().catch(() => ({}));
        if (!res.ok) {
            throw new Error(data.error || ("HTTP " + res.status));
        }
        return data;
    }

    function goalText(goal) {
        if (goal === "BULK") return t("goalBulk");
        if (goal === "CUT") return t("goalCut");
        if (goal === "RECOMP") return t("goalRecomp");
        if (goal === "ALL") return t("goalAll");
        return t("goalMaintain");
    }

    function mealTypeText(type) {
        if (type === "BREAKFAST") return t("mealBreakfast");
        if (type === "DINNER") return t("mealDinner");
        if (type === "SNACK") return t("mealSnack");
        return t("mealLunch");
    }

    function feelingText(f) {
        if (f === "GREAT") return t("feelGreat");
        if (f === "TIRED") return t("feelTired");
        return t("feelGood");
    }

    function categoryText(cat) {
        if (cat === "NUTRITION") return t("catNutrition");
        if (cat === "RECOVERY") return t("catRecovery");
        if (cat === "PROMO") return t("catPromo");
        return t("catTraining");
    }

    // ==================== THEME (WHITE / DARK) ====================

    function applyTheme() {
        const isDark = state.theme === "dark";
        document.documentElement.setAttribute("data-theme", isDark ? "dark" : "light");
        const btn = document.getElementById("btn-theme-toggle");
        if (btn) btn.textContent = isDark ? "☀️" : "🌙";
        const meta = document.querySelector('meta[name="theme-color"]');
        if (meta) meta.setAttribute("content", isDark ? "#0D0A0B" : "#6B1D2F");
    }

    // ==================== I18N ====================

    function applyTranslations() {
        document.documentElement.lang = state.lang;
        document.querySelectorAll("[data-i18n]").forEach(el => {
            const key = el.getAttribute("data-i18n");
            el.textContent = t(key);
        });
        document.querySelectorAll("[data-i18n-ph]").forEach(el => {
            const key = el.getAttribute("data-i18n-ph");
            el.setAttribute("placeholder", t(key));
        });
        document.querySelectorAll(".lang-btn").forEach(btn => {
            btn.classList.toggle("active", btn.getAttribute("data-lang") === state.lang);
        });
    }

    function pickBannerField(settings, baseKey) {
        if (!settings) return "";
        if (state.lang === "kk" && settings[baseKey + "_kk"] && settings[baseKey + "_kk"].trim()) {
            return settings[baseKey + "_kk"];
        }
        if (state.lang === "en" && settings[baseKey + "_en"] && settings[baseKey + "_en"].trim()) {
            return settings[baseKey + "_en"];
        }
        return settings[baseKey] || "";
    }

    function pickArticleField(article, field) {
        if (state.lang === "kk") {
            const v = article[field + "Kk"];
            if (v && v.trim()) return v;
        }
        if (state.lang === "en") {
            const v = article[field + "En"];
            if (v && v.trim()) return v;
        }
        return article[field] || "";
    }

    // ==================== BANNER & ARTICLES ====================

    function renderBannerHtml(settings, isAuthenticated) {
        if (!settings || settings.banner_enabled === "false") return "";
        state.lastSettings = settings;
        const badge = esc(pickBannerField(settings, "banner_badge") || "Совет дня");
        const title = esc(pickBannerField(settings, "banner_title"));
        const text = esc(pickBannerField(settings, "banner_text"));
        const cta = esc(pickBannerField(settings, "banner_cta"));
        const btnHtml = (isAuthenticated && cta)
            ? `<button class="btn btn-white" onclick="window.goView('nutrition')">${cta}</button>`
            : "";
        return `
            <div class="promo-banner">
                <div>
                    <span class="promo-badge">${badge}</span>
                    <h2>${title}</h2>
                    <p>${text}</p>
                </div>
                ${btnHtml}
            </div>
        `;
    }

    function renderArticlesGrid(containerId, articles) {
        const box = document.getElementById(containerId);
        if (!box) return;
        state.publicArticles = articles || [];
        if (!articles || articles.length === 0) {
            box.innerHTML = `<div class="empty-state">—</div>`;
            return;
        }
        box.innerHTML = articles.map(a => `
            <div class="article-card" onclick="window.openArticle(${a.id})">
                <div>
                    <span class="tag ${a.category === 'PROMO' ? 'tag-promo' : ''}">${esc(categoryText(a.category))}</span>
                    <h3 style="font-size:17px;color:var(--bordo-dark);margin:10px 0 6px;">${esc(pickArticleField(a, "title"))}</h3>
                    <p style="font-size:13.5px;color:var(--text-muted);">${esc(pickArticleField(a, "summary"))}</p>
                </div>
                <div style="display:flex;justify-content:space-between;align-items:center;margin-top:8px;font-size:12.5px;">
                    <span style="color:var(--text-muted);">${esc(a.createdAt || "")}</span>
                    <strong style="color:var(--bordo);">${esc(t("readMore"))}</strong>
                </div>
            </div>
        `).join("");
    }

    window.openArticle = function (id) {
        const art = state.publicArticles.find(a => a.id === id) || state.adminArticlesCache.find(a => a.id === id);
        if (!art) return;
        document.getElementById("modal-art-cat").textContent = categoryText(art.category);
        document.getElementById("modal-art-title").textContent = pickArticleField(art, "title");
        document.getElementById("modal-art-content").textContent = pickArticleField(art, "content");
        document.getElementById("article-modal").classList.remove("hidden");
    };

    // ==================== NAVIGATION ====================

    function showAuthState(authenticated) {
        document.getElementById("view-auth").classList.toggle("hidden", authenticated);
        document.getElementById("main-nav").classList.toggle("hidden", !authenticated);
        document.getElementById("mobile-nav").classList.toggle("hidden", !authenticated);
        document.getElementById("user-pill").classList.toggle("hidden", !authenticated);

        if (authenticated && state.user) {
            document.getElementById("header-user-name").textContent = state.user.fullName;
            const roleBadge = document.getElementById("header-user-role");
            roleBadge.textContent = state.user.role;
            roleBadge.classList.toggle("user-role", state.user.role !== "ADMIN");
            document.getElementById("nav-admin-btn").classList.toggle("hidden", state.user.role !== "ADMIN");
            document.getElementById("mnav-admin-btn").classList.toggle("hidden", state.user.role !== "ADMIN");
        } else {
            ["dashboard", "workouts", "nutrition", "progress", "admin"].forEach(v => {
                document.getElementById("view-" + v).classList.add("hidden");
            });
            loadPublicHome();
        }
    }

    window.goView = function (view) {
        if (!state.user) return;
        if (view === "admin" && state.user.role !== "ADMIN") view = "dashboard";
        state.currentView = view;

        ["dashboard", "workouts", "nutrition", "progress", "admin"].forEach(v => {
            document.getElementById("view-" + v).classList.toggle("hidden", v !== view);
        });
        document.querySelectorAll(".nav-btn, .mnav-btn").forEach(btn => {
            btn.classList.toggle("active", btn.getAttribute("data-view") === view);
        });
        window.scrollTo({ top: 0, behavior: "smooth" });

        if (view === "dashboard") loadDashboard();
        else if (view === "workouts") loadWorkouts();
        else if (view === "nutrition") loadNutrition();
        else if (view === "progress") loadProgress();
        else if (view === "admin") loadAdmin();
    };

    // ==================== PUBLIC HOME ====================

    async function loadPublicHome() {
        try {
            const data = await api("/api/public/home");
            document.getElementById("guest-banner-slot").innerHTML = renderBannerHtml(data.settings, false);
            renderArticlesGrid("guest-articles-grid", data.articles);
        } catch (e) {
            console.error(e);
        }
    }

    // ==================== DASHBOARD ====================

    async function loadDashboard() {
        try {
            const [data, localMeals] = await Promise.all([
                api(`/api/dashboard?lang=${encodeURIComponent(state.lang)}`),
                api(`/api/meals?date=${encodeURIComponent(todayISO())}`).catch(() => null)
            ]);
            state.user = data.user;
            state.targets = data.targets;

            const todayKcal = localMeals && localMeals.totals ? localMeals.totals.calories : data.todaySummary.calories;
            const todayProt = localMeals && localMeals.totals ? Math.round(localMeals.totals.protein) : data.todaySummary.protein;

            document.getElementById("dash-banner-slot").innerHTML = renderBannerHtml(data.settings, true);
            document.getElementById("dash-username").textContent = data.user.fullName;
            document.getElementById("dash-goal-text").textContent = goalText(data.user.goal);

            document.getElementById("stat-dash-kcal").textContent = todayKcal;
            document.getElementById("stat-dash-kcal-norm").textContent = `/ ${data.targets.calories} kcal`;
            document.getElementById("stat-dash-prot").textContent = `${todayProt} g`;
            document.getElementById("stat-dash-prot-norm").textContent = `/ ${data.targets.protein} g`;
            document.getElementById("stat-dash-workouts").textContent = data.workoutsCount;
            document.getElementById("stat-dash-bju").textContent = `${t("normBju")}: ${data.targets.bjuRatio || ""}`;
            document.getElementById("stat-dash-weight").textContent = `${data.user.weightKg} kg`;
            document.getElementById("stat-dash-water").textContent = `${t("normWater")}: ${data.targets.waterLiters} L`;
            document.getElementById("dash-ai-tip").textContent = data.aiCoachTip;

            renderArticlesGrid("dash-articles-grid", data.articles);
        } catch (e) {
            toast(e.message, true);
        }
    }

    // ==================== WORKOUTS ====================

    function showAiWorkoutResult(aiData) {
        const box = document.getElementById("workout-preview-box");
        const txt = document.getElementById("workout-preview-text");
        txt.textContent = aiData.feedback || "";
        const isDanger = !!aiData.hasDanger || (aiData.warnings && aiData.warnings.length > 0);
        box.classList.toggle("danger", isDanger);
        box.classList.remove("hidden");
        setTimeout(() => {
            box.scrollIntoView({ behavior: "smooth", block: "nearest" });
        }, 60);
    }

    async function loadWorkouts() {
        try {
            const data = await api("/api/workouts");
            state.workoutsCache = data.workouts || [];
            renderWorkoutsList();
        } catch (e) {
            toast(e.message, true);
        }
    }

    function renderWorkoutsList() {
        const box = document.getElementById("workouts-list");
        if (!state.workoutsCache.length) {
            box.innerHTML = `<div class="empty-state">${esc(t("noWorkouts"))}</div>`;
            return;
        }
        box.innerHTML = state.workoutsCache.map(w => {
            const hasAlert = w.aiFeedback && (w.aiFeedback.includes("⛔") || w.aiFeedback.includes("⚠"));
            return `
            <div class="item-card">
                <div class="item-head">
                    <div>
                        <div class="item-title">${esc(w.title)}</div>
                        <div class="item-meta">
                            <span>📅 ${esc(w.workoutDate)}</span>
                            <span>⏱ ${w.durationMin} min</span>
                            <span class="tag">${esc(feelingText(w.feeling))}</span>
                        </div>
                    </div>
                    <div style="display:flex;gap:6px;">
                        <button class="btn btn-outline btn-sm" onclick="window.editWorkout(${w.id})">${esc(t("editBtn"))}</button>
                        <button class="btn btn-danger btn-sm" onclick="window.deleteWorkout(${w.id})">${esc(t("deleteBtn"))}</button>
                    </div>
                </div>
                <div class="workout-notes">${esc(w.notes)}</div>
                ${w.aiFeedback ? `
                    <div class="ai-box ${hasAlert ? 'ai-danger' : ''}">
                        <div class="ai-box-title">✦ ${esc(t("aiFeedbackLabel"))}</div>
                        <div>${esc(w.aiFeedback)}</div>
                    </div>` : ""}
            </div>
        `;
        }).join("");
    }

    window.editWorkout = function (id) {
        const w = state.workoutsCache.find(x => x.id === id);
        if (!w) return;
        document.getElementById("workout-edit-id").value = w.id;
        document.getElementById("workout-date").value = w.workoutDate;
        document.getElementById("workout-duration").value = w.durationMin;
        document.getElementById("workout-title").value = w.title;
        document.getElementById("workout-feeling").value = w.feeling;
        document.getElementById("workout-notes").value = w.notes;
        document.getElementById("btn-workout-cancel").classList.remove("hidden");
        window.scrollTo({ top: 0, behavior: "smooth" });
    };

    window.deleteWorkout = async function (id) {
        try {
            await api(`/api/workouts?id=${id}`, { method: "DELETE" });
            toast(t("deletedMsg"));
            loadWorkouts();
        } catch (e) {
            toast(e.message, true);
        }
    };

    function resetWorkoutForm() {
        document.getElementById("workout-edit-id").value = "0";
        document.getElementById("workout-date").value = todayISO();
        document.getElementById("workout-duration").value = "60";
        document.getElementById("workout-title").value = "";
        document.getElementById("workout-notes").value = "";
        document.getElementById("btn-workout-cancel").classList.add("hidden");
    }

    // ==================== NUTRITION ====================

    function populateProfileForm() {
        if (!state.user) return;
        document.getElementById("prof-fullname").value = state.user.fullName;
        document.getElementById("prof-goal").value = state.user.goal;
        document.getElementById("prof-gender").value = state.user.gender;
        document.getElementById("prof-age").value = state.user.age;
        document.getElementById("prof-height").value = state.user.heightCm;
        document.getElementById("prof-weight").value = state.user.weightKg;
        document.getElementById("prof-activity").value = state.user.activityLevel;
        const wpwEl = document.getElementById("prof-workouts-per-week");
        if (wpwEl) wpwEl.value = String(state.user.workoutsPerWeek != null ? state.user.workoutsPerWeek : 3);
    }

    function setMacroBar(prefix, current, target, unit) {
        const pct = target > 0 ? Math.min(100, Math.round((current / target) * 100)) : 0;
        const label = document.getElementById(`bar-${prefix}-label`);
        const fill = document.getElementById(`bar-${prefix}-fill`);
        label.textContent = `${Math.round(current)} / ${Math.round(target)} ${unit}`;
        fill.style.width = pct + "%";
        fill.classList.toggle("over", current > target * 1.12);
    }

    async function loadNutrition() {
        populateProfileForm();
        const dateEl = document.getElementById("meal-date");
        if (!dateEl.value) dateEl.value = todayISO();
        try {
            const data = await api(`/api/meals?date=${encodeURIComponent(dateEl.value)}`);
            state.targets = data.targets;
            setMacroBar("kcal", data.totals.calories, data.targets.calories, "kcal");
            setMacroBar("prot", data.totals.protein, data.targets.protein, "g");
            setMacroBar("fat", data.totals.fat, data.targets.fat, "g");
            setMacroBar("carbs", data.totals.carbs, data.targets.carbs, "g");
            document.getElementById("lbl-water").textContent = `${data.targets.waterLiters} L`;
            document.getElementById("lbl-bju").textContent = data.targets.bjuRatio || "";

            const listEl = document.getElementById("meals-list");
            if (!data.meals || !data.meals.length) {
                listEl.innerHTML = `<div class="empty-state">${esc(t("noMeals"))}</div>`;
                return;
            }
            listEl.innerHTML = data.meals.map(m => `
                <div class="item-card">
                    <div class="item-head">
                        <div>
                            <span class="tag">${esc(mealTypeText(m.mealType))}</span>
                            <div class="item-title" style="margin-top:6px;">${esc(m.description)}</div>
                            <div class="item-meta" style="margin-top:4px;">
                                <strong>${Math.round(m.calories)} kcal</strong>
                                <span>Б: ${m.protein}g</span>
                                <span>Ж: ${m.fat}g</span>
                                <span>У: ${m.carbs}g</span>
                            </div>
                        </div>
                        <button class="btn btn-danger btn-sm" onclick="window.deleteMeal(${m.id})">${esc(t("deleteBtn"))}</button>
                    </div>
                    ${m.aiNote ? `<div class="ai-box" style="margin-top:8px;padding:10px 13px;font-size:13px;">${esc(m.aiNote)}</div>` : ""}
                </div>
            `).join("");
        } catch (e) {
            toast(e.message, true);
        }
    }

    window.fillMealExample = function (text) {
        document.getElementById("meal-description").value = text;
        document.getElementById("meal-description").focus();
    };

    window.deleteMeal = async function (id) {
        try {
            await api(`/api/meals?id=${id}`, { method: "DELETE" });
            toast(t("deletedMsg"));
            loadNutrition();
        } catch (e) {
            toast(e.message, true);
        }
    };

    // ==================== PROGRESS & SVG CHARTS ====================

    async function loadProgress() {
        if (!document.getElementById("weight-date").value) {
            document.getElementById("weight-date").value = todayISO();
        }
        if (state.user && !document.getElementById("weight-value").value) {
            document.getElementById("weight-value").value = state.user.weightKg;
        }
        try {
            const data = await api("/api/progress");
            renderWeightChart(data.weightLogs || []);
            renderCaloriesChart(data.calorieHistory || [], data.targets.calories);
            renderWeightHistory(data.weightLogs || []);
        } catch (e) {
            toast(e.message, true);
        }
    }

    function chartColors() {
        const dark = state.theme === "dark";
        return {
            grid: dark ? "#3A252B" : "#EAD6DB",
            muted: dark ? "#B6A3A8" : "#6C585D",
            label: dark ? "#F6EFF1" : "#4E1220",
            stroke: dark ? "#D44767" : "#6B1D2F",
            pointStroke: dark ? "#161113" : "#FFFFFF"
        };
    }

    function renderWeightChart(logs) {
        const box = document.getElementById("weight-chart-container");
        if (!logs || logs.length < 2) {
            box.innerHTML = `<div class="empty-state">${esc(t("noWeights"))}</div>`;
            return;
        }
        const col = chartColors();
        const W = 620, H = 240, padL = 48, padR = 24, padT = 22, padB = 34;
        const weights = logs.map(l => Number(l.weightKg));
        const minW = Math.floor(Math.min(...weights) - 1);
        const maxW = Math.ceil(Math.max(...weights) + 1);
        const spanW = Math.max(1, maxW - minW);

        const pts = logs.map((l, idx) => {
            const x = padL + (idx * (W - padL - padR)) / Math.max(1, logs.length - 1);
            const y = H - padB - ((Number(l.weightKg) - minW) / spanW) * (H - padT - padB);
            return { x, y, w: Number(l.weightKg), d: l.logDate, note: l.note || "" };
        });

        const linePoints = pts.map(p => `${p.x.toFixed(1)},${p.y.toFixed(1)}`).join(" ");
        const areaPoints = `${pts[0].x.toFixed(1)},${H - padB} ${linePoints} ${pts[pts.length - 1].x.toFixed(1)},${H - padB}`;

        let gridLines = "";
        for (let i = 0; i <= 4; i++) {
            const y = padT + (i * (H - padT - padB)) / 4;
            const val = (maxW - (i * spanW) / 4).toFixed(1);
            gridLines += `<line x1="${padL}" y1="${y}" x2="${W - padR}" y2="${y}" stroke="${col.grid}" stroke-dasharray="4 4"/>`;
            gridLines += `<text x="${padL - 8}" y="${y + 4}" text-anchor="end" font-size="11" fill="${col.muted}">${val}</text>`;
        }

        const circles = pts.map((p, idx) => {
            const showDate = logs.length <= 7 || idx === 0 || idx === logs.length - 1 || idx % Math.ceil(logs.length / 5) === 0;
            return `
                <circle cx="${p.x}" cy="${p.y}" r="5.5" fill="${col.stroke}" stroke="${col.pointStroke}" stroke-width="2">
                    <title>${esc(p.d)}: ${p.w} kg ${p.note ? "(" + esc(p.note) + ")" : ""}</title>
                </circle>
                <text x="${p.x}" y="${p.y - 10}" text-anchor="middle" font-size="11" font-weight="700" fill="${col.label}">${p.w}</text>
                ${showDate ? `<text x="${p.x}" y="${H - 10}" text-anchor="middle" font-size="10.5" fill="${col.muted}">${esc(p.d.slice(5))}</text>` : ""}
            `;
        }).join("");

        box.innerHTML = `
            <svg class="chart-svg" viewBox="0 0 ${W} ${H}">
                <defs>
                    <linearGradient id="bordoArea" x1="0" y1="0" x2="0" y2="1">
                        <stop offset="0%" stop-color="${col.stroke}" stop-opacity="0.3"/>
                        <stop offset="100%" stop-color="${col.stroke}" stop-opacity="0.02"/>
                    </linearGradient>
                </defs>
                ${gridLines}
                <polygon points="${areaPoints}" fill="url(#bordoArea)"/>
                <polyline points="${linePoints}" fill="none" stroke="${col.stroke}" stroke-width="3" stroke-linecap="round" stroke-linejoin="round"/>
                ${circles}
            </svg>
        `;
    }

    function renderCaloriesChart(history, targetKcal) {
        const box = document.getElementById("calories-chart-container");
        if (!history || !history.length) {
            box.innerHTML = `<div class="empty-state">${esc(t("noCalHistory"))}</div>`;
            return;
        }
        const col = chartColors();
        const W = 540, H = 220, padL = 48, padR = 16, padT = 20, padB = 34;
        const maxVal = Math.max(targetKcal * 1.15, ...history.map(h => Number(h.calories)), 1000);
        const slot = (W - padL - padR) / history.length;
        const barW = Math.min(36, slot * 0.62);

        const targetY = H - padB - (targetKcal / maxVal) * (H - padT - padB);
        const bars = history.map((h, i) => {
            const val = Number(h.calories);
            const barH = (val / maxVal) * (H - padT - padB);
            const x = padL + i * slot + (slot - barW) / 2;
            const y = H - padB - barH;
            const fill = val > targetKcal * 1.12 ? "#D94048" : col.stroke;
            return `
                <rect x="${x}" y="${y}" width="${barW}" height="${barH}" rx="6" fill="${fill}">
                    <title>${esc(h.date)}: ${val} kcal</title>
                </rect>
                <text x="${x + barW / 2}" y="${y - 6}" text-anchor="middle" font-size="10.5" font-weight="700" fill="${col.label}">${val}</text>
                <text x="${x + barW / 2}" y="${H - 10}" text-anchor="middle" font-size="10.5" fill="${col.muted}">${esc(h.date.slice(5))}</text>
            `;
        }).join("");

        box.innerHTML = `
            <svg class="chart-svg" viewBox="0 0 ${W} ${H}">
                <line x1="${padL}" y1="${targetY}" x2="${W - padR}" y2="${targetY}" stroke="${col.stroke}" stroke-width="1.5" stroke-dasharray="5 4"/>
                <text x="${padL - 6}" y="${targetY + 4}" text-anchor="end" font-size="10.5" font-weight="700" fill="${col.stroke}">${Math.round(targetKcal)}</text>
                ${bars}
            </svg>
        `;
    }

    function renderWeightHistory(logs) {
        const box = document.getElementById("weight-history-list");
        if (!logs || !logs.length) {
            box.innerHTML = `<div class="empty-state">${esc(t("noWeights"))}</div>`;
            return;
        }
        const reversed = logs.slice().reverse();
        box.innerHTML = reversed.map(l => `
            <div class="item-card" style="padding:12px 14px;margin-bottom:10px;">
                <div class="item-head" style="margin:0;">
                    <div>
                        <strong style="color:var(--bordo);font-size:16px;">${l.weightKg} kg</strong>
                        <span style="margin-left:10px;font-size:12.5px;color:var(--text-muted);">📅 ${esc(l.logDate)}</span>
                        ${l.note ? `<div style="font-size:13px;color:var(--text-muted);margin-top:3px;">${esc(l.note)}</div>` : ""}
                    </div>
                    <button class="btn btn-danger btn-sm" onclick="window.deleteWeight(${l.id})">${esc(t("deleteBtn"))}</button>
                </div>
            </div>
        `).join("");
    }

    window.deleteWeight = async function (id) {
        try {
            await api(`/api/progress/weight?id=${id}`, { method: "DELETE" });
            const prog = await api("/api/progress");
            if (state.user && prog.weightLogs && prog.weightLogs.length > 0) {
                const latestWeight = Number(prog.weightLogs[prog.weightLogs.length - 1].weightKg);
                if (latestWeight !== Number(state.user.weightKg)) {
                    const updated = await api("/api/profile", {
                        method: "POST",
                        body: JSON.stringify({
                            fullName: state.user.fullName,
                            goal: state.user.goal,
                            gender: state.user.gender,
                            age: state.user.age,
                            heightCm: state.user.heightCm,
                            weightKg: latestWeight,
                            activityLevel: state.user.activityLevel,
                            workoutsPerWeek: state.user.workoutsPerWeek != null ? state.user.workoutsPerWeek : 3
                        })
                    });
                    state.user = updated.user;
                    state.targets = updated.targets;
                }
            }
            toast(t("deletedMsg"));
            loadProgress();
        } catch (e) {
            toast(e.message, true);
        }
    };

    // ==================== ADMIN PANEL ====================

    function switchAdminTab(tab) {
        state.adminTab = tab;
        ["stats", "ai", "content", "users"].forEach(k => {
            document.getElementById("admin-tab-" + k).classList.toggle("hidden", k !== tab);
        });
        document.querySelectorAll(".subtab").forEach(btn => {
            btn.classList.toggle("active", btn.getAttribute("data-admin-tab") === tab);
        });
    }

    async function loadAdmin() {
        try {
            const data = await api("/api/admin/overview");
            const st = data.stats;

            document.getElementById("adm-total-users").textContent = st.totalUsers;
            document.getElementById("adm-active-sessions").textContent = st.activeSessions;
            document.getElementById("adm-total-workouts").textContent = st.totalWorkouts;
            document.getElementById("adm-total-meals").textContent = st.totalMeals;

            const mins = Math.floor(st.uptimeSeconds / 60);
            const secs = st.uptimeSeconds % 60;
            document.getElementById("adm-system-health").innerHTML = `
                <div><strong>DB:</strong> <span class="tag tag-guide">${esc(st.dbStatus)}</span></div>
                <div><strong>Java Runtime:</strong> ${esc(st.javaVersion)}</div>
                <div><strong>Server Uptime:</strong> ${mins}m ${secs}s</div>
                <div><strong>JVM Memory:</strong> ${st.memoryUsedMb} MB / ${st.memoryMaxMb} MB</div>
                <div><strong>AI Rules / Articles:</strong> ${st.totalAiRules} / ${st.totalArticles}</div>
            `;

            const goals = st.goalsDistribution || {};
            const totalG = Math.max(1, (goals.RECOMP || 0) + (goals.BULK || 0) + (goals.CUT || 0) + (goals.MAINTAIN || 0));
            document.getElementById("adm-goals-dist").innerHTML = ["RECOMP", "BULK", "CUT", "MAINTAIN"].map(g => {
                const cnt = goals[g] || 0;
                const pct = Math.round((cnt / totalG) * 100);
                return `
                    <div class="macro-row">
                        <div class="macro-head"><span>${esc(goalText(g))}</span><span>${cnt} (${pct}%)</span></div>
                        <div class="progress-track"><div class="progress-fill" style="width:${pct}%"></div></div>
                    </div>
                `;
            }).join("");

            document.getElementById("adm-logs-tbody").innerHTML = (st.recentLogs || []).map(l => `
                <tr>
                    <td style="white-space:nowrap;color:var(--text-muted);">${esc(l.time)}</td>
                    <td><strong>${esc(l.actor)}</strong></td>
                    <td><span class="tag">${esc(l.action)}</span></td>
                    <td>${esc(l.details)}</td>
                </tr>
            `).join("");

            // Settings (Prompt + Multilingual Banner)
            const set = data.settings || {};
            document.getElementById("adm-system-prompt").value = set.ai_system_prompt || "";
            document.getElementById("adm-banner-enabled").checked = set.banner_enabled !== "false";
            document.getElementById("adm-banner-badge").value = set.banner_badge || "";
            document.getElementById("adm-banner-title").value = set.banner_title || "";
            document.getElementById("adm-banner-text").value = set.banner_text || "";
            document.getElementById("adm-banner-cta").value = set.banner_cta || "";

            document.getElementById("adm-banner-badge-kk").value = set.banner_badge_kk || "";
            document.getElementById("adm-banner-title-kk").value = set.banner_title_kk || "";
            document.getElementById("adm-banner-text-kk").value = set.banner_text_kk || "";
            document.getElementById("adm-banner-cta-kk").value = set.banner_cta_kk || "";

            document.getElementById("adm-banner-badge-en").value = set.banner_badge_en || "";
            document.getElementById("adm-banner-title-en").value = set.banner_title_en || "";
            document.getElementById("adm-banner-text-en").value = set.banner_text_en || "";
            document.getElementById("adm-banner-cta-en").value = set.banner_cta_en || "";

            // AI Rules
            state.adminRulesCache = data.aiRules || [];
            document.getElementById("adm-rules-list").innerHTML = state.adminRulesCache.map(r => `
                <div class="item-card">
                    <div class="item-head">
                        <div>
                            <span class="tag ${r.ruleType === 'BAN' ? 'tag-ban' : 'tag-guide'}">${esc(r.ruleType)}</span>
                            <span class="tag">${esc(goalText(r.targetGoal))}</span>
                            ${!r.active ? '<span class="tag" style="opacity:0.6">OFF</span>' : ""}
                            <div class="item-title" style="margin-top:6px;">${esc(r.title)}</div>
                        </div>
                        <div style="display:flex;gap:6px;">
                            <button class="btn btn-outline btn-sm" onclick="window.editRule(${r.id})">${esc(t("editBtn"))}</button>
                            <button class="btn btn-danger btn-sm" onclick="window.deleteRule(${r.id})">${esc(t("deleteBtn"))}</button>
                        </div>
                    </div>
                    ${r.keywords ? `<div style="font-size:12px;color:var(--bordo);margin-bottom:6px;"><strong>Keywords:</strong> ${esc(r.keywords)}</div>` : ""}
                    <div style="font-size:13.5px;color:var(--text);">${esc(r.instruction)}</div>
                </div>
            `).join("");

            // Articles
            state.adminArticlesCache = data.articles || [];
            document.getElementById("adm-articles-list").innerHTML = state.adminArticlesCache.map(a => `
                <div class="item-card">
                    <div class="item-head">
                        <div>
                            <span class="tag ${a.category === 'PROMO' ? 'tag-promo' : ''}">${esc(categoryText(a.category))}</span>
                            ${!a.published ? '<span class="tag">DRAFT</span>' : ""}
                            <div class="item-title" style="margin-top:6px;">${esc(pickArticleField(a, "title"))}</div>
                        </div>
                        <div style="display:flex;gap:6px;">
                            <button class="btn btn-outline btn-sm" onclick="window.editArticle(${a.id})">${esc(t("editBtn"))}</button>
                            <button class="btn btn-danger btn-sm" onclick="window.deleteArticle(${a.id})">${esc(t("deleteBtn"))}</button>
                        </div>
                    </div>
                    <div style="font-size:13px;color:var(--text-muted);">${esc(pickArticleField(a, "summary"))}</div>
                </div>
            `).join("");

            // Users
            document.getElementById("adm-users-tbody").innerHTML = (data.users || []).map(u => {
                const isSelf = state.user && u.id === state.user.id;
                const toggleRole = u.role === "ADMIN" ? "USER" : "ADMIN";
                const toggleLabel = u.role === "ADMIN" ? t("makeUser") : t("makeAdmin");
                return `
                    <tr>
                        <td><strong>${esc(u.fullName)}</strong><div style="font-size:12px;color:var(--text-muted);">@${esc(u.username)}</div></td>
                        <td><span class="role-badge ${u.role === 'ADMIN' ? '' : 'user-role'}">${esc(u.role)}</span></td>
                        <td>${esc(goalText(u.goal))}</td>
                        <td>${u.workoutCount} / ${u.mealCount}</td>
                        <td style="font-size:12px;color:var(--text-muted);">${esc(u.createdAt)}</td>
                        <td>
                            ${isSelf ? '<span style="font-size:12px;color:var(--text-muted);">You</span>' : `
                                <div style="display:flex;gap:6px;flex-wrap:wrap;">
                                    <button class="btn btn-outline btn-sm" onclick="window.setUserRole(${u.id}, '${toggleRole}')">${esc(toggleLabel)}</button>
                                    <button class="btn btn-danger btn-sm" onclick="window.deleteUser(${u.id})">${esc(t("deleteBtn"))}</button>
                                </div>
                            `}
                        </td>
                    </tr>
                `;
            }).join("");

        } catch (e) {
            toast(e.message, true);
        }
    }

    window.editRule = function (id) {
        const r = state.adminRulesCache.find(x => x.id === id);
        if (!r) return;
        document.getElementById("rule-edit-id").value = r.id;
        document.getElementById("rule-title").value = r.title;
        document.getElementById("rule-type").value = r.ruleType;
        document.getElementById("rule-goal").value = r.targetGoal;
        document.getElementById("rule-keywords").value = r.keywords || "";
        document.getElementById("rule-instruction").value = r.instruction;
        document.getElementById("rule-active").checked = !!r.active;
        document.getElementById("btn-rule-cancel").classList.remove("hidden");
        document.getElementById("form-admin-rule").scrollIntoView({ behavior: "smooth", block: "center" });
    };

    window.deleteRule = async function (id) {
        try {
            await api(`/api/admin/ai-rules?id=${id}`, { method: "DELETE" });
            toast(t("deletedMsg"));
            loadAdmin();
        } catch (e) { toast(e.message, true); }
    };

    window.editArticle = function (id) {
        const a = state.adminArticlesCache.find(x => x.id === id);
        if (!a) return;
        document.getElementById("art-edit-id").value = a.id;
        document.getElementById("art-title").value = a.title || "";
        document.getElementById("art-category").value = a.category || "TRAINING";
        document.getElementById("art-summary").value = a.summary || "";
        document.getElementById("art-content").value = a.content || "";
        document.getElementById("art-title-kk").value = a.titleKk || "";
        document.getElementById("art-summary-kk").value = a.summaryKk || "";
        document.getElementById("art-content-kk").value = a.contentKk || "";
        document.getElementById("art-title-en").value = a.titleEn || "";
        document.getElementById("art-summary-en").value = a.summaryEn || "";
        document.getElementById("art-content-en").value = a.contentEn || "";
        document.getElementById("art-published").checked = !!a.published;
        document.getElementById("btn-art-cancel").classList.remove("hidden");
        document.getElementById("form-admin-article").scrollIntoView({ behavior: "smooth", block: "center" });
    };

    window.deleteArticle = async function (id) {
        try {
            await api(`/api/admin/articles?id=${id}`, { method: "DELETE" });
            toast(t("deletedMsg"));
            loadAdmin();
        } catch (e) { toast(e.message, true); }
    };

    window.setUserRole = async function (userId, role) {
        try {
            await api("/api/admin/users/role", { method: "POST", body: JSON.stringify({ userId, role }) });
            toast(t("savedMsg"));
            loadAdmin();
        } catch (e) { toast(e.message, true); }
    };

    window.deleteUser = async function (id) {
        try {
            await api(`/api/admin/users?id=${id}`, { method: "DELETE" });
            toast(t("deletedMsg"));
            loadAdmin();
        } catch (e) { toast(e.message, true); }
    };

    // ==================== EVENT BINDINGS ====================

    function bindEvents() {
        // Theme toggle (Light White / Dark Black)
        document.getElementById("btn-theme-toggle").addEventListener("click", () => {
            state.theme = state.theme === "dark" ? "light" : "dark";
            localStorage.setItem("ga_theme", state.theme);
            applyTheme();
            if (state.user && state.currentView === "progress") loadProgress();
        });

        // Password visibility eye buttons
        document.querySelectorAll("[data-toggle-pass]").forEach(btn => {
            btn.addEventListener("click", () => {
                const input = document.getElementById(btn.getAttribute("data-toggle-pass"));
                if (!input) return;
                const showing = input.type === "text";
                input.type = showing ? "password" : "text";
                btn.classList.toggle("showing", !showing);
                btn.innerHTML = showing ? SVG_EYE_OPEN : SVG_EYE_OFF;
            });
        });

        // Language switcher (instantly translates UI, banner/ad, articles & AI)
        document.querySelectorAll(".lang-btn").forEach(btn => {
            btn.addEventListener("click", () => {
                state.lang = btn.getAttribute("data-lang");
                localStorage.setItem("ga_lang", state.lang);
                applyTranslations();
                if (state.user) {
                    window.goView(state.currentView);
                } else {
                    loadPublicHome();
                }
            });
        });

        // Admin banner language tabs
        document.querySelectorAll(".banner-lang-tab").forEach(btn => {
            btn.addEventListener("click", () => {
                const bl = btn.getAttribute("data-blang");
                ["ru", "kk", "en"].forEach(l => {
                    document.getElementById("adm-banner-fields-" + l).classList.toggle("hidden", l !== bl);
                });
                document.querySelectorAll(".banner-lang-tab").forEach(b => {
                    const active = b.getAttribute("data-blang") === bl;
                    b.style.background = active ? "#6B1D2F" : "";
                    b.style.color = active ? "#fff" : "";
                });
            });
        });

        // Admin article language tabs
        document.querySelectorAll(".art-lang-tab").forEach(btn => {
            btn.addEventListener("click", () => {
                const al = btn.getAttribute("data-alang");
                ["ru", "kk", "en"].forEach(l => {
                    document.getElementById("art-fields-" + l).classList.toggle("hidden", l !== al);
                });
                document.querySelectorAll(".art-lang-tab").forEach(b => {
                    const active = b.getAttribute("data-alang") === al;
                    b.style.background = active ? "#6B1D2F" : "";
                    b.style.color = active ? "#fff" : "";
                });
            });
        });

        // Navigation (desktop & mobile bottom bar)
        document.querySelectorAll(".nav-btn, .mnav-btn").forEach(btn => {
            btn.addEventListener("click", () => window.goView(btn.getAttribute("data-view")));
        });
        document.getElementById("brand-logo").addEventListener("click", () => {
            if (state.user) window.goView("dashboard");
        });

        // Auth tabs
        document.getElementById("tab-login-btn").addEventListener("click", () => {
            document.getElementById("tab-login-btn").classList.add("active");
            document.getElementById("tab-register-btn").classList.remove("active");
            document.getElementById("form-login").classList.remove("hidden");
            document.getElementById("form-register").classList.add("hidden");
        });
        document.getElementById("tab-register-btn").addEventListener("click", () => {
            document.getElementById("tab-register-btn").classList.add("active");
            document.getElementById("tab-login-btn").classList.remove("active");
            document.getElementById("form-register").classList.remove("hidden");
            document.getElementById("form-login").classList.add("hidden");
        });

        // Login
        document.getElementById("form-login").addEventListener("submit", async e => {
            e.preventDefault();
            try {
                const data = await api("/api/auth/login", {
                    method: "POST",
                    body: JSON.stringify({
                        username: document.getElementById("login-username").value,
                        password: document.getElementById("login-password").value,
                        lang: state.lang
                    })
                });
                state.user = data.user;
                state.targets = data.targets;
                showAuthState(true);
                window.goView("dashboard");
            } catch (err) { toast(err.message, true); }
        });

        // Register
        document.getElementById("form-register").addEventListener("submit", async e => {
            e.preventDefault();
            try {
                const data = await api("/api/auth/register", {
                    method: "POST",
                    body: JSON.stringify({
                        fullName: document.getElementById("reg-fullname").value,
                        username: document.getElementById("reg-username").value,
                        password: document.getElementById("reg-password").value,
                        goal: document.getElementById("reg-goal").value,
                        gender: document.getElementById("reg-gender").value,
                        age: Number(document.getElementById("reg-age").value),
                        heightCm: Number(document.getElementById("reg-height").value),
                        weightKg: Number(document.getElementById("reg-weight").value),
                        activityLevel: document.getElementById("reg-activity").value,
                        workoutsPerWeek: Number(document.getElementById("reg-workouts-per-week").value || 3),
                        lang: state.lang
                    })
                });
                state.user = data.user;
                state.targets = data.targets;
                showAuthState(true);
                window.goView("dashboard");
                toast(t("savedMsg"));
            } catch (err) { toast(err.message, true); }
        });

        // Logout (also clear login inputs & hide password)
        document.getElementById("btn-logout").addEventListener("click", async () => {
            await api("/api/auth/logout", { method: "POST" }).catch(() => {});
            state.user = null;
            document.getElementById("form-login").reset();
            const lp = document.getElementById("login-password");
            if (lp) lp.type = "password";
            document.querySelectorAll("[data-toggle-pass]").forEach(btn => {
                btn.classList.remove("showing");
                btn.innerHTML = SVG_EYE_OPEN;
            });
            showAuthState(false);
        });

        // Workout submit & instant AI feedback
        document.getElementById("form-workout").addEventListener("submit", async e => {
            e.preventDefault();
            const btn = e.target.querySelector('button[type="submit"]');
            if (btn) btn.disabled = true;
            try {
                const res = await api("/api/workouts", {
                    method: "POST",
                    body: JSON.stringify({
                        id: Number(document.getElementById("workout-edit-id").value || 0),
                        workoutDate: document.getElementById("workout-date").value,
                        durationMin: Number(document.getElementById("workout-duration").value || 60),
                        title: document.getElementById("workout-title").value,
                        feeling: document.getElementById("workout-feeling").value,
                        notes: document.getElementById("workout-notes").value,
                        lang: state.lang
                    })
                });
                state.workoutsCache = res.workouts || [];
                renderWorkoutsList();
                showAiWorkoutResult(res.ai);
                resetWorkoutForm();
                toast(t("aiReadyMsg"));
            } catch (err) { toast(err.message, true); }
            finally { if (btn) btn.disabled = false; }
        });

        // Preview AI advice button
        document.getElementById("btn-workout-preview").addEventListener("click", async () => {
            const notesVal = document.getElementById("workout-notes").value.trim();
            const titleVal = document.getElementById("workout-title").value.trim();
            if (!notesVal && !titleVal) {
                toast(state.lang === "kk" ? "Алдымен жаттығу бағдарламасын жазыңыз" :
                      state.lang === "en" ? "Please write your workout notes first" :
                      "Сначала напишите упражнения в поле программы!", true);
                document.getElementById("workout-notes").focus();
                return;
            }
            const btn = document.getElementById("btn-workout-preview");
            btn.disabled = true;
            try {
                const res = await api("/api/workouts/ai-advice", {
                    method: "POST",
                    body: JSON.stringify({
                        title: titleVal,
                        notes: notesVal,
                        lang: state.lang
                    })
                });
                showAiWorkoutResult(res);
                toast(t("aiReadyMsg"));
            } catch (err) { toast(err.message, true); }
            finally { btn.disabled = false; }
        });

        document.getElementById("btn-workout-cancel").addEventListener("click", resetWorkoutForm);

        // Profile update
        document.getElementById("form-profile").addEventListener("submit", async e => {
            e.preventDefault();
            try {
                const res = await api("/api/profile", {
                    method: "POST",
                    body: JSON.stringify({
                        fullName: document.getElementById("prof-fullname").value,
                        goal: document.getElementById("prof-goal").value,
                        gender: document.getElementById("prof-gender").value,
                        age: Number(document.getElementById("prof-age").value),
                        heightCm: Number(document.getElementById("prof-height").value),
                        weightKg: Number(document.getElementById("prof-weight").value),
                        activityLevel: document.getElementById("prof-activity").value,
                        workoutsPerWeek: Number(document.getElementById("prof-workouts-per-week").value || 3)
                    })
                });
                state.user = res.user;
                state.targets = res.targets;
                document.getElementById("header-user-name").textContent = state.user.fullName;
                toast(t("savedMsg"));
                loadNutrition();
            } catch (err) { toast(err.message, true); }
        });

        // Meals
        document.getElementById("meal-date").addEventListener("change", loadNutrition);
        document.getElementById("form-meal").addEventListener("submit", async e => {
            e.preventDefault();
            try {
                await api("/api/meals", {
                    method: "POST",
                    body: JSON.stringify({
                        mealDate: document.getElementById("meal-date").value || todayISO(),
                        mealType: document.getElementById("meal-type").value,
                        description: document.getElementById("meal-description").value,
                        lang: state.lang
                    })
                });
                document.getElementById("meal-description").value = "";
                toast(t("aiReadyMsg"));
                loadNutrition();
            } catch (err) { toast(err.message, true); }
        });

        // Weight log
        document.getElementById("form-weight").addEventListener("submit", async e => {
            e.preventDefault();
            try {
                await api("/api/progress/weight", {
                    method: "POST",
                    body: JSON.stringify({
                        logDate: document.getElementById("weight-date").value || todayISO(),
                        weightKg: Number(document.getElementById("weight-value").value),
                        note: document.getElementById("weight-note").value
                    })
                });
                document.getElementById("weight-note").value = "";
                toast(t("savedMsg"));
                loadProgress();
            } catch (err) { toast(err.message, true); }
        });

        // Admin subtabs
        document.querySelectorAll(".subtab").forEach(btn => {
            btn.addEventListener("click", () => switchAdminTab(btn.getAttribute("data-admin-tab")));
        });

        // Admin system prompt
        document.getElementById("form-admin-prompt").addEventListener("submit", async e => {
            e.preventDefault();
            try {
                await api("/api/admin/settings", {
                    method: "POST",
                    body: JSON.stringify({ ai_system_prompt: document.getElementById("adm-system-prompt").value })
                });
                toast(t("savedMsg"));
            } catch (err) { toast(err.message, true); }
        });

        // Admin AI Rule
        document.getElementById("form-admin-rule").addEventListener("submit", async e => {
            e.preventDefault();
            try {
                await api("/api/admin/ai-rules", {
                    method: "POST",
                    body: JSON.stringify({
                        id: Number(document.getElementById("rule-edit-id").value || 0),
                        title: document.getElementById("rule-title").value,
                        ruleType: document.getElementById("rule-type").value,
                        targetGoal: document.getElementById("rule-goal").value,
                        keywords: document.getElementById("rule-keywords").value,
                        instruction: document.getElementById("rule-instruction").value,
                        active: document.getElementById("rule-active").checked
                    })
                });
                document.getElementById("rule-edit-id").value = "0";
                document.getElementById("form-admin-rule").reset();
                document.getElementById("rule-active").checked = true;
                document.getElementById("btn-rule-cancel").classList.add("hidden");
                toast(t("savedMsg"));
                loadAdmin();
            } catch (err) { toast(err.message, true); }
        });

        document.getElementById("btn-rule-cancel").addEventListener("click", () => {
            document.getElementById("rule-edit-id").value = "0";
            document.getElementById("form-admin-rule").reset();
            document.getElementById("rule-active").checked = true;
            document.getElementById("btn-rule-cancel").classList.add("hidden");
        });

        // Admin Banner (all 3 languages)
        document.getElementById("form-admin-banner").addEventListener("submit", async e => {
            e.preventDefault();
            try {
                await api("/api/admin/settings", {
                    method: "POST",
                    body: JSON.stringify({
                        banner_enabled: document.getElementById("adm-banner-enabled").checked ? "true" : "false",
                        banner_badge: document.getElementById("adm-banner-badge").value,
                        banner_title: document.getElementById("adm-banner-title").value,
                        banner_text: document.getElementById("adm-banner-text").value,
                        banner_cta: document.getElementById("adm-banner-cta").value,
                        banner_badge_kk: document.getElementById("adm-banner-badge-kk").value,
                        banner_title_kk: document.getElementById("adm-banner-title-kk").value,
                        banner_text_kk: document.getElementById("adm-banner-text-kk").value,
                        banner_cta_kk: document.getElementById("adm-banner-cta-kk").value,
                        banner_badge_en: document.getElementById("adm-banner-badge-en").value,
                        banner_title_en: document.getElementById("adm-banner-title-en").value,
                        banner_text_en: document.getElementById("adm-banner-text-en").value,
                        banner_cta_en: document.getElementById("adm-banner-cta-en").value
                    })
                });
                toast(t("savedMsg"));
            } catch (err) { toast(err.message, true); }
        });

        // Admin Article (all 3 languages)
        document.getElementById("form-admin-article").addEventListener("submit", async e => {
            e.preventDefault();
            try {
                await api("/api/admin/articles", {
                    method: "POST",
                    body: JSON.stringify({
                        id: Number(document.getElementById("art-edit-id").value || 0),
                        title: document.getElementById("art-title").value,
                        category: document.getElementById("art-category").value,
                        summary: document.getElementById("art-summary").value,
                        content: document.getElementById("art-content").value,
                        titleKk: document.getElementById("art-title-kk").value,
                        summaryKk: document.getElementById("art-summary-kk").value,
                        contentKk: document.getElementById("art-content-kk").value,
                        titleEn: document.getElementById("art-title-en").value,
                        summaryEn: document.getElementById("art-summary-en").value,
                        contentEn: document.getElementById("art-content-en").value,
                        published: document.getElementById("art-published").checked
                    })
                });
                document.getElementById("art-edit-id").value = "0";
                document.getElementById("form-admin-article").reset();
                document.getElementById("art-published").checked = true;
                document.getElementById("btn-art-cancel").classList.add("hidden");
                toast(t("savedMsg"));
                loadAdmin();
            } catch (err) { toast(err.message, true); }
        });

        document.getElementById("btn-art-cancel").addEventListener("click", () => {
            document.getElementById("art-edit-id").value = "0";
            document.getElementById("form-admin-article").reset();
            document.getElementById("art-published").checked = true;
            document.getElementById("btn-art-cancel").classList.add("hidden");
        });

        // Article modal close
        document.getElementById("modal-art-close").addEventListener("click", () => {
            document.getElementById("article-modal").classList.add("hidden");
        });
        document.getElementById("article-modal").addEventListener("click", e => {
            if (e.target.id === "article-modal") {
                document.getElementById("article-modal").classList.add("hidden");
            }
        });
    }

    // ==================== BOOT ====================

    async function init() {
        applyTheme();
        applyTranslations();
        bindEvents();
        document.getElementById("workout-date").value = todayISO();
        document.getElementById("meal-date").value = todayISO();
        document.getElementById("weight-date").value = todayISO();

        try {
            const me = await api("/api/auth/me");
            if (me.authenticated) {
                state.user = me.user;
                state.targets = me.targets;
                showAuthState(true);
                window.goView("dashboard");
            } else {
                showAuthState(false);
            }
        } catch (e) {
            showAuthState(false);
        }
    }

    document.addEventListener("DOMContentLoaded", init);
})();
