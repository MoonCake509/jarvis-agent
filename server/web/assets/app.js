// Тонкий клиент веб-сервера Jarvis: загружает JSON и рисует страницы без фреймворков.
(function () {
  "use strict";

  function esc(value) {
    return String(value === null || value === undefined ? "" : value)
      .replace(/&/g, "&amp;")
      .replace(/</g, "&lt;")
      .replace(/>/g, "&gt;")
      .replace(/"/g, "&quot;");
  }

  function fmtMoney(value) {
    var n = Number(value || 0);
    return (Math.round(n * 100) / 100).toString() + " \u20bd";
  }

  function getJson(url) {
    return fetch(url, { credentials: "same-origin" }).then(function (resp) {
      if (resp.status === 401) {
        window.location.href = "/web/login";
        throw new Error("unauthorized");
      }
      if (!resp.ok) {
        return resp.text().then(function (t) {
          throw new Error("HTTP " + resp.status + ": " + t);
        });
      }
      return resp.json();
    });
  }

  function setHtml(id, html) {
    var el = document.getElementById(id);
    if (el) el.innerHTML = html;
  }

  function loadSummary(period) {
    var dateInput = document.getElementById("summary-date");
    var date = dateInput && dateInput.value ? "&date=" + encodeURIComponent(dateInput.value) : "";
    setHtml("summary-body", '<p class="muted">Загрузка…</p>');
    getJson("/api/v1/web/summary?period=" + encodeURIComponent(period) + date)
      .then(function (data) {
        var s = data.sections || {};
        var html = '<div class="card"><h2>Текст сводки</h2><pre class="text">' + esc(data.text) + "</pre></div>";
        var w = s.weather;
        html += '<div class="card"><h2>Погода</h2><div>' + (w
          ? esc(w.temp_c) + " \u00b0C" + (w.feels_like_c !== null && w.feels_like_c !== undefined ? " (ощущается " + esc(w.feels_like_c) + " \u00b0C)" : "") + ", " + esc(w.condition || "") + " \u00b7 " + esc(w.at || "")
          : "погода не обновлялась") + "</div></div>";
        html += '<div class="card"><h2>Календарь</h2>';
        if (!s.calendar || !s.calendar.length) {
          html += '<div class="muted">в календаре пусто</div>';
        } else {
          html += '<ul class="items">' + s.calendar.map(function (e) {
            return "<li>" + esc(e.title) + " <span class=\"badge\">" + esc(e.date) + "</span></li>";
          }).join("") + "</ul>";
        }
        html += "</div>";
        html += '<div class="card"><h2>Задачи</h2>';
        if (!s.tasks || !s.tasks.length) {
          html += '<div class="muted">задач нет</div>';
        } else {
          html += '<ul class="items">' + s.tasks.map(function (t) {
            return "<li>" + esc(t.title || t.kind) + ' <span class="badge">' + esc(t.source) + "</span></li>";
          }).join("") + "</ul>";
        }
        html += "</div>";
        var fin = s.finance || {};
        var fs = fin.summary || {};
        html += '<div class="card"><h2>Финансы</h2><div>Потрачено: <b>' + esc(fmtMoney(fs.total)) + "</b> (" + esc(fs.count || 0) + " операций)</div>";
        if (fin.subscriptions && fin.subscriptions.length) {
          html += '<div class="muted" style="margin-top:6px">Ближайшие списания: ' + fin.subscriptions.slice(0, 5).map(function (x) {
            return esc(x.name) + " — " + esc(fmtMoney(x.amount)) + " (" + esc(x.next_charge) + ")";
          }).join("; ") + "</div>";
        }
        html += "</div>";
        var h = s.health || {};
        html += '<div class="card"><h2>Здоровье</h2><div>Шаги: <b>' + esc(h.steps !== undefined ? h.steps : h.steps_total) + "</b>, сон: " +
          esc(h.sleep_hours !== undefined ? h.sleep_hours : h.sleep_hours_avg) + " ч, вес: " + esc(h.weight_kg) + " кг, пульс: " + esc(h.pulse_avg) + "</div></div>";
        setHtml("summary-body", html);
      })
      .catch(function (err) {
        setHtml("summary-body", '<div class="card error">Не удалось загрузить сводку: ' + esc(err.message) + "</div>");
      });
  }

  function loadFinance() {
    var sel = document.getElementById("finance-period");
    var period = sel ? sel.value : "week";
    setHtml("finance-body", '<p class="muted">Загрузка…</p>');
    getJson("/api/v1/web/finance?period=" + encodeURIComponent(period))
      .then(function (data) {
        var html = '<div class="card"><div>Период: <b>' + esc(data.summary.period.label) + "</b> \u00b7 всего: <b>" + esc(fmtMoney(data.total)) +
          "</b> \u00b7 операций: " + esc(data.count) + "</div></div>";
        html += '<div class="card"><h2>По категориям</h2>';
        if (!data.by_category.length) {
          html += '<div class="muted">расходов за период нет</div>';
        } else {
          html += "<table><thead><tr><th>Категория</th><th>Сумма</th><th>Доля</th></tr></thead><tbody>" +
            data.by_category.map(function (c) {
              return "<tr><td>" + esc(c.category) + "</td><td>" + esc(fmtMoney(c.amount)) + "</td><td>" + esc(Math.round((c.share || 0) * 1000) / 10) + "%</td></tr>";
            }).join("") + "</tbody></table>";
        }
        html += "</div>";
        html += '<div class="card"><h2>Подписки</h2>';
        if (!data.subscriptions || !data.subscriptions.length) {
          html += '<div class="muted">подписок нет</div>';
        } else {
          html += "<table><thead><tr><th>Название</th><th>Сумма</th><th>Период</th><th>Списание</th></tr></thead><tbody>" +
            data.subscriptions.map(function (s) {
              return "<tr><td>" + esc(s.name) + "</td><td>" + esc(fmtMoney(s.amount)) + "</td><td>" + esc(s.period) + "</td><td>" + esc(s.next_charge || "—") + "</td></tr>";
            }).join("") + "</tbody></table>";
        }
        html += "</div>";
        setHtml("finance-body", html);
      })
      .catch(function (err) {
        setHtml("finance-body", '<div class="card error">Не удалось загрузить финансы: ' + esc(err.message) + "</div>");
      });
  }

  function loadHealth() {
    var dateInput = document.getElementById("health-date");
    var date = dateInput && dateInput.value ? "?date=" + encodeURIComponent(dateInput.value) : "";
    setHtml("health-body", '<p class="muted">Загрузка…</p>');
    getJson("/api/v1/web/health" + date)
      .then(function (h) {
        var html = '<div class="card"><h2>Показатели за ' + esc(h.date) + "</h2><table><tbody>" +
          "<tr><th>Шаги</th><td>" + esc(h.steps) + "</td></tr>" +
          "<tr><th>Сон, ч</th><td>" + esc(h.sleep_hours) + "</td></tr>" +
          "<tr><th>Вес, кг</th><td>" + esc(h.weight_kg) + "</td></tr>" +
          "<tr><th>Пульс</th><td>" + esc(h.pulse_avg) + "</td></tr>" +
          "<tr><th>Калории</th><td>" + esc(h.calories) + "</td></tr>" +
          "<tr><th>Вода, мл</th><td>" + esc(h.water_ml) + "</td></tr>" +
          "</tbody></table></div>";
        html += '<div class="card"><h2>Трекер (последние значения)</h2>';
        if (!h.tracker || !h.tracker.length) {
          html += '<div class="muted">показатели трекера ещё не поступали</div>';
        } else {
          html += "<table><thead><tr><th>Вид</th><th>Значение</th><th>Ед.</th><th>Когда</th><th>Устройство</th></tr></thead><tbody>" +
            h.tracker.map(function (m) {
              return "<tr><td>" + esc(m.kind) + "</td><td>" + esc(m.value) + "</td><td>" + esc(m.unit) + "</td><td>" + esc(m.at) + "</td><td>" + esc(m.device) + "</td></tr>";
            }).join("") + "</tbody></table>";
        }
        html += "</div>";
        setHtml("health-body", html);
      })
      .catch(function (err) {
        setHtml("health-body", '<div class="card error">Не удалось загрузить здоровье: ' + esc(err.message) + "</div>");
      });
  }

  function loadTasks() {
    setHtml("tasks-body", '<p class="muted">Загрузка…</p>');
    getJson("/api/v1/web/tasks")
      .then(function (data) {
        var html = '<div class="card"><h2>Фоновые задачи сервера</h2>';
        if (!data.items.length) {
          html += '<div class="muted">задач нет</div>';
        } else {
          html += "<table><thead><tr><th>#</th><th>Тип</th><th>Название</th><th>Расписание</th><th>Следующий запуск</th></tr></thead><tbody>" +
            data.items.map(function (t) {
              return "<tr><td>" + esc(t.id) + "</td><td>" + esc(t.kind) + "</td><td>" + esc(t.title) + "</td><td>" + esc(t.schedule) + "</td><td>" + esc(t.next_run || "—") + "</td></tr>";
            }).join("") + "</tbody></table>";
        }
        html += "</div>";
        html += '<div class="card"><h2>Синхронизированные задачи и напоминания</h2>';
        if (!data.sync_items.length) {
          html += '<div class="muted">синхронизированных задач нет</div>';
        } else {
          html += "<table><thead><tr><th>Тип</th><th>ID</th><th>Заголовок</th><th>Обновлено</th></tr></thead><tbody>" +
            data.sync_items.map(function (t) {
              var p = t.payload || {};
              var title = p.title || p.text || p.name || "—";
              return "<tr><td>" + esc(t.type) + "</td><td>" + esc(t.id) + "</td><td>" + esc(title) + "</td><td>" + esc(t.updated_at) + "</td></tr>";
            }).join("") + "</tbody></table>";
        }
        html += "</div>";
        setHtml("tasks-body", html);
      })
      .catch(function (err) {
        setHtml("tasks-body", '<div class="card error">Не удалось загрузить задачи: ' + esc(err.message) + "</div>");
      });
  }

  document.addEventListener("DOMContentLoaded", function () {
    var page = document.body.getAttribute("data-page");
    if (page === "digest") {
      var dayBtn = document.getElementById("btn-day");
      var weekBtn = document.getElementById("btn-week");
      if (dayBtn) dayBtn.addEventListener("click", function () { dayBtn.classList.add("active"); if (weekBtn) weekBtn.classList.remove("active"); loadSummary("day"); });
      if (weekBtn) weekBtn.addEventListener("click", function () { weekBtn.classList.add("active"); if (dayBtn) dayBtn.classList.remove("active"); loadSummary("week"); });
      var refresh = document.getElementById("summary-refresh");
      if (refresh) refresh.addEventListener("click", function () {
        loadSummary(weekBtn && weekBtn.classList.contains("active") ? "week" : "day");
      });
      loadSummary("day");
    } else if (page === "finance") {
      var sel = document.getElementById("finance-period");
      if (sel) sel.addEventListener("change", loadFinance);
      var rf = document.getElementById("finance-refresh");
      if (rf) rf.addEventListener("click", loadFinance);
      loadFinance();
    } else if (page === "health") {
      var rh = document.getElementById("health-refresh");
      if (rh) rh.addEventListener("click", loadHealth);
      loadHealth();
    } else if (page === "tasks") {
      loadTasks();
    }
  });
})();
