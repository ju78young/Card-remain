/* 법카잔여계산기 — 화면 그리기와 버튼 처리.
   계산·저장은 안드로이드(Kotlin)가 하고, 이 파일은 받은 JSON 을 그리기만 한다.

   다만 안드로이드 다리가 없거나 호출이 실패해도 화면이 '불러오는 중…' 에 멈추지 않도록
   같은 일을 하는 JS 저장소(Local)와 JS 문자 파서를 함께 둔다.
   다리가 정상이면 Kotlin 쪽을, 아니면 Local 을 쓴다(Local 은 기기 브라우저 저장소에 기록). */
(function () {
  'use strict';

  var appEl = document.getElementById('app');
  var sheetRoot = document.getElementById('sheetRoot');
  var toastEl = document.getElementById('toast');
  var state = null;
  var toastTimer = null;

  // 'week' | 'history' — 위쪽 탭
  var view = 'week';
  // PDF 로 만들 때 영수증 사진을 함께 넣을지 (기본: 함께)
  var pdfInclude = true;

  // 'bridge' = 안드로이드(Kotlin) 다리, 'local' = 이 파일 안의 저장소
  var MODE = 'unknown';
  var bridgeError = '';

  // ------------------------------------------------------------ 날짜 도우미

  var WEEKDAYS = ['월', '화', '수', '목', '금', '토', '일'];

  function pad2(n) { return (n < 10 ? '0' : '') + n; }

  function isoOf(d) { return d.getFullYear() + '-' + pad2(d.getMonth() + 1) + '-' + pad2(d.getDate()); }

  function parseIso(s) {
    var p = String(s || '').split('-');
    if (p.length !== 3) return null;
    var y = Number(p[0]), m = Number(p[1]), d = Number(p[2]);
    if (!y || !m || !d) return null;
    var date = new Date(y, m - 1, d);
    if (date.getFullYear() !== y || date.getMonth() !== m - 1 || date.getDate() !== d) return null;
    return date;
  }

  function mondayOf(d) {
    var x = new Date(d.getFullYear(), d.getMonth(), d.getDate());
    x.setDate(x.getDate() - ((x.getDay() + 6) % 7));
    return x;
  }

  function addDays(d, n) { return new Date(d.getFullYear(), d.getMonth(), d.getDate() + n); }

  function weekdayKo(d) { return WEEKDAYS[(d.getDay() + 6) % 7]; }

  function mmddOf(d) { return (d.getMonth() + 1) + '/' + d.getDate(); }

  function todayDate() {
    var n = new Date();
    return new Date(n.getFullYear(), n.getMonth(), n.getDate());
  }

  // ------------------------------------------------------------ 다리

  /**
   * 안드로이드 WebView 의 자바 다리(addJavascriptInterface)는 메서드의 수신자(this)가
   * 주입된 객체 그 자신일 때만 실행된다. 수신자를 떼어 apply(null, ...) 처럼 부르면
   * Chromium 이 "Java bridge method can't be invoked on a non-injected object" 를 던진다.
   * 그래서 반드시 다리 자신을 수신자로 넘긴다.
   */
  function callBridge(name, args) {
    var bridge = window.CardBridge;
    if (bridge && typeof bridge[name] === 'function') {
      var raw = bridge[name].apply(bridge, args || []);
      return raw ? JSON.parse(raw) : null;
    }
    if (window.PreviewBridge && typeof window.PreviewBridge.call === 'function') {
      return window.PreviewBridge.call(name, args || []);
    }
    return null;
  }

  function call(name, args) {
    if (MODE === 'local') return localCall(name, args);
    if (MODE === 'preview') {
      // 미리보기(상태를 직접 넣은 화면)에서는 다리가 없으므로 JS 저장소로 처리한다
      try {
        var preview = callBridge(name, args);
        if (preview) return preview;
      } catch (e) { /* 미리보기에는 다리가 없다 */ }
      return localCall(name, args);
    }
    try {
      var result = callBridge(name, args);
      if (result) { MODE = 'bridge'; return result; }
    } catch (e) {
      bridgeError = String((e && e.message) || e);
      console.error('bridge ' + name + ' 실패', e);
      // 이미 다리로 동작 중이면 이 호출만 실패로 알리고(빈 저장소로 갈아타 데이터를 감추지 않는다)
      if (MODE === 'bridge') return null;
      MODE = 'local';
      return localCall(name, args);
    }
    if (MODE === 'bridge') return null;
    // 다리 객체가 아예 없다 → 기기 저장 모드
    MODE = 'local';
    return localCall(name, args);
  }

  function applyState(next) {
    if (!next || !next.week) return;
    state = next;
    render();
  }

  // ------------------------------------------------------------ JS 저장소(폴백)
  // Kotlin 의 BudgetBook/StateJson/CardSmsParser 와 같은 결과를 내는 축소판.
  // 다리가 죽어도 앱을 쓸 수 있게 하고, 다리가 살아나면 쓰이지 않는다.
  // (영수증 파일과 ZIP·PDF 내보내기는 기기 저장이 필요하므로 다리에서만 된다)

  var Local = (function () {
    var KEY = 'corpcard.local.v2';
    var DEFAULT_BUDGET = 120000;
    var db = null;

    function blank() { return { defaultBudget: DEFAULT_BUDGET, selected: null, weeks: {} }; }

    function load() {
      if (db) return db;
      db = blank();
      try {
        var raw = window.localStorage ? window.localStorage.getItem(KEY) : null;
        if (raw) {
          var saved = JSON.parse(raw);
          if (saved && typeof saved === 'object') {
            var budget = Number(saved.defaultBudget);
            if (budget > 0) db.defaultBudget = budget;
            if (saved.selected) db.selected = saved.selected;
            if (saved.weeks && typeof saved.weeks === 'object') db.weeks = saved.weeks;
          }
        }
      } catch (e) {
        console.warn('브라우저 저장소를 쓸 수 없어 메모리에만 기록합니다', e);
      }
      if (!db.selected) db.selected = isoOf(mondayOf(todayDate()));
      return db;
    }

    function save() {
      try {
        if (window.localStorage) window.localStorage.setItem(KEY, JSON.stringify(db));
      } catch (e) { /* 메모리에만 남긴다 */ }
    }

    function weekKeyOf(date) { return isoOf(mondayOf(date)); }

    function weekOrCreate(key) {
      var w = db.weeks[key];
      if (!w || typeof w !== 'object') {
        w = { budget: db.defaultBudget, entries: [], closed: false, savedAt: '' };
        db.weeks[key] = w;
      }
      if (!w.entries) w.entries = [];
      if (typeof w.budget !== 'number') w.budget = db.defaultBudget;
      return w;
    }

    function weekOrNull(key) {
      var w = db.weeks[key];
      return w && typeof w === 'object' ? w : null;
    }

    function newId() {
      return Math.random().toString(16).slice(2, 10) + Math.random().toString(16).slice(2, 6);
    }

    function addEntryRaw(date, place, amount, time) {
      var w = weekOrCreate(weekKeyOf(date));
      var entry = {
        id: newId(),
        date: isoOf(date),
        place: String(place || '').trim(),
        amount: Number(amount) || 0,
        time: String(time || ''),
        receipts: []
      };
      w.entries.push(entry);
      return entry;
    }

    function findEntry(id) {
      for (var key in db.weeks) {
        if (!Object.prototype.hasOwnProperty.call(db.weeks, key)) continue;
        var list = db.weeks[key].entries || [];
        for (var i = 0; i < list.length; i++) if (list[i].id === id) return list[i];
      }
      return null;
    }

    function findWeekOfEntry(id) {
      for (var key in db.weeks) {
        if (!Object.prototype.hasOwnProperty.call(db.weeks, key)) continue;
        var list = db.weeks[key].entries || [];
        for (var i = 0; i < list.length; i++) if (list[i].id === id) return db.weeks[key];
      }
      return null;
    }

    function receiptCountOf(entries) {
      var n = 0;
      for (var i = 0; i < entries.length; i++) n += (entries[i].receipts || []).length;
      return n;
    }

    // ---------------- 요약

    function summary(key, today) {
      var monday = parseIso(key) || mondayOf(today);
      var friday = addDays(monday, 4);
      var record = weekOrNull(key) || { budget: db.defaultBudget, entries: [], closed: false, savedAt: '' };
      var entries = record.entries || [];
      var budget = Number(record.budget) || 0;

      var spent = 0;
      for (var i = 0; i < entries.length; i++) spent += Number(entries[i].amount) || 0;

      var remain = budget - spent;
      var dailyBase = Math.round(budget / 5);
      var percent = budget <= 0 ? 0 : Math.round(spent * 100 / budget);

      var todayIso = isoOf(today);
      var todayInWeek = todayIso >= isoOf(monday) && todayIso <= isoOf(friday);
      var todayIndex = todayInWeek ? (today.getDay() + 6) % 7 : -1;
      var daysLeft = todayInWeek ? 5 - todayIndex : (todayIso < isoOf(monday) ? 5 : 0);
      var perDayLeft = remain > 0 && daysLeft > 0 ? Math.floor(remain / daysLeft) : 0;

      var days = [];
      for (var d = 0; d < 5; d++) {
        var dayDate = addDays(monday, d);
        var dayEntries = entries.filter(function (entry) {
          var idx = parseIso(entry.date) ? (parseIso(entry.date).getDay() + 6) % 7 : -1;
          return idx >= 5 ? d === 4 : idx === d;
        }).sort(function (a, b) {
          if (a.date !== b.date) return a.date < b.date ? -1 : 1;
          if ((a.time || '') !== (b.time || '')) return (a.time || '') < (b.time || '') ? -1 : 1;
          return 0;
        });
        var daySpent = 0;
        for (var j = 0; j < dayEntries.length; j++) daySpent += Number(dayEntries[j].amount) || 0;
        days.push({
          index: d,
          date: isoOf(dayDate),
          mmdd: mmddOf(dayDate),
          weekday: weekdayKo(dayDate),
          isToday: isoOf(dayDate) === todayIso,
          spent: daySpent,
          receiptCount: receiptCountOf(dayEntries),
          entries: dayEntries.map(function (entry) {
            var ed = parseIso(entry.date) || dayDate;
            return {
              id: entry.id,
              date: entry.date,
              place: entry.place || '',
              amount: Number(entry.amount) || 0,
              time: entry.time || '',
              mmdd: mmddOf(ed),
              weekend: (ed.getDay() === 0 || ed.getDay() === 6),
              weekday: weekdayKo(ed),
              receipts: entry.receipts || []
            };
          })
        });
      }

      var todaySpent = 0;
      for (var k = 0; k < entries.length; k++) {
        if (entries[k].date === todayIso) todaySpent += Number(entries[k].amount) || 0;
      }

      return {
        key: key,
        monday: monday,
        friday: friday,
        budget: budget,
        spent: spent,
        remain: remain,
        percent: percent,
        dailyBase: dailyBase,
        daysLeft: daysLeft,
        perDayLeft: perDayLeft,
        todayInWeek: todayInWeek,
        todaySpent: todaySpent,
        todayBase: dailyBase,
        todayRemain: dailyBase - todaySpent,
        overspent: spent > budget,
        budgetIsCustom: budget !== db.defaultBudget,
        closed: !!record.closed,
        savedAt: record.savedAt || '',
        entryCount: entries.length,
        receiptCount: receiptCountOf(entries),
        days: days
      };
    }

    function rangeLabel(monday, friday) {
      var left = (monday.getMonth() + 1) + '.' + monday.getDate() + '(' + weekdayKo(monday) + ')';
      var right = monday.getMonth() === friday.getMonth()
        ? friday.getDate() + '(' + weekdayKo(friday) + ')'
        : (friday.getMonth() + 1) + '.' + friday.getDate() + '(' + weekdayKo(friday) + ')';
      return left + ' ~ ' + right;
    }

    function badgeFor(diff) {
      if (diff === 0) return '이번 주';
      if (diff === -1) return '지난 주';
      if (diff === 1) return '다음 주';
      return diff < 0 ? (-diff) + '주 전' : diff + '주 후';
    }

    function daysBetween(a, b) {
      return Math.round((b.getTime() - a.getTime()) / 86400000);
    }

    function historyList(today) {
      var thisMonday = mondayOf(today);
      var list = [];
      for (var key in db.weeks) {
        if (!Object.prototype.hasOwnProperty.call(db.weeks, key)) continue;
        var monday = parseIso(key);
        if (!monday) continue;
        var record = db.weeks[key];
        var entries = record.entries || [];
        var isCurrentClosed = !!record.closed && isoOf(monday) === isoOf(thisMonday);
        if (monday > thisMonday) continue;
        if (isoOf(monday) === isoOf(thisMonday) && !isCurrentClosed) continue;
        if (!entries.length && !record.closed) continue;
        var spent = 0;
        for (var i = 0; i < entries.length; i++) spent += Number(entries[i].amount) || 0;
        var budget = Number(record.budget) || 0;
        list.push({
          key: key,
          monday: isoOf(monday),
          friday: isoOf(addDays(monday, 4)),
          range: rangeLabel(monday, addDays(monday, 4)),
          badge: badgeFor(Math.round(daysBetween(thisMonday, monday) / 7)),
          budget: budget,
          spent: spent,
          remain: budget - spent,
          count: entries.length,
          receiptCount: receiptCountOf(entries),
          closed: !!record.closed,
          savedAt: record.savedAt || ''
        });
      }
      list.sort(function (a, b) { return a.monday < b.monday ? 1 : (a.monday > b.monday ? -1 : 0); });
      return list;
    }

    function buildState() {
      load();
      var today = todayDate();
      var todayIso = isoOf(today);
      var todayMonday = mondayOf(today);
      if (!db.selected) db.selected = isoOf(todayMonday);
      var s = summary(db.selected, today);
      var diff = Math.round(daysBetween(todayMonday, s.monday) / 7);

      var weeksWithData = [];
      for (var key in db.weeks) {
        if (!Object.prototype.hasOwnProperty.call(db.weeks, key)) continue;
        var e = db.weeks[key].entries || [];
        if (e.length) weeksWithData.push(key);
      }

      return {
        ok: true,
        today: todayIso,
        todayLabel: (today.getMonth() + 1) + '월 ' + today.getDate() + '일 ' + weekdayKo(today) + '요일',
        todayWeek: isoOf(todayMonday),
        selected: s.key,
        defaultBudget: db.defaultBudget,
        appVersion: '1.1.0-local',
        week: {
          key: s.key,
          monday: isoOf(s.monday),
          friday: isoOf(s.friday),
          range: rangeLabel(s.monday, s.friday),
          badge: badgeFor(diff),
          relation: diff === 0 ? 'current' : (diff < 0 ? 'past' : 'future'),
          budget: s.budget,
          spent: s.spent,
          remain: s.remain,
          percent: s.percent,
          dailyBase: s.dailyBase,
          daysLeft: s.daysLeft,
          perDayLeft: s.perDayLeft,
          todayInWeek: s.todayInWeek,
          todaySpent: s.todaySpent,
          todayBase: s.todayBase,
          todayRemain: s.todayRemain,
          overspent: s.overspent,
          budgetIsCustom: s.budgetIsCustom,
          closed: s.closed,
          savedAt: s.savedAt,
          entryCount: s.entryCount,
          receiptCount: s.receiptCount,
          days: s.days,
          weeksWithData: weeksWithData
        },
        history: historyList(today)
      };
    }

    // ---------------- 문자 파서 (CardSmsParser 축소판)

    var BAD_AMOUNT_BEFORE = ['잔액', '누적', '잔여', '한도', '포인트', '적립', '합계', '총액', '이용가능', '가능금액'];

    var KEYWORDS = ['Web발신', 'web발신', 'WEB발신', '웹발신', '승인취소', '부분취소', '매입취소',
      '승인번호', '승인', '취소', '거절', '일시불', '할부', '무이자', '유이자',
      '국내', '해외', '정상', '결제', '이용', '완료', '사용내역', '내역', '금액',
      '잔액', '누적', '포인트', '한도', '알림', '안내', '입니다', '님',
      '체크카드', '신용카드', '법인카드', '개인카드', '직불카드', '체크', '카드'];

    var ISSUERS = ['신한카드', '삼성카드', '현대카드', '국민카드', 'KB국민카드', '롯데카드', '하나카드',
      '우리카드', '농협카드', 'NH카드', '비씨카드', 'BC카드', 'IBK카드', '기업카드',
      '카카오뱅크', '카카오카드', '토스뱅크', '토스카드', '케이뱅크', '씨티카드',
      '우체국카드', '새마을금고', '수협카드', '광주카드', '전북카드', '제주카드'];

    var ISSUER_SHORT = ['신한', '삼성', '현대', '국민', '롯데', '하나', '우리', '농협', '비씨', 'BC', 'NH', 'KB', 'IBK'];

    function normalizeSms(raw) {
      return String(raw || '')
        .replace(/\u00A0/g, ' ')
        .replace(/　/g, ' ')
        .replace(/，/g, ',')
        .replace(/．/g, '.')
        .replace(/：/g, ':')
        .replace(/\r\n/g, '\n')
        .replace(/\r/g, '\n');
    }

    function replaceAll(text, needle, repl) {
      if (!needle) return text;
      return text.split(needle).join(repl);
    }

    function containsAny(text, list) {
      for (var i = 0; i < list.length; i++) if (text.indexOf(list[i]) >= 0) return true;
      return false;
    }

    function safeDate(y, m, d) {
      if (y < 1900 || y > 2200 || m < 1 || m > 12 || d < 1 || d > 31) return null;
      var date = new Date(y, m - 1, d);
      if (date.getFullYear() !== y || date.getMonth() !== m - 1 || date.getDate() !== d) return null;
      return date;
    }

    function resolveYear(month, day, today) {
      var thisYear = safeDate(today.getFullYear(), month, day);
      if (!thisYear) return null;
      var diff = daysBetween(today, thisYear);
      var candidate;
      if (diff > 180) candidate = safeDate(today.getFullYear() - 1, month, day) || thisYear;
      else if (-diff > 300) candidate = safeDate(today.getFullYear() + 1, month, day) || thisYear;
      else candidate = thisYear;
      var back = daysBetween(today, candidate);
      return (back >= -400 && back <= 400) ? candidate : thisYear;
    }

    function findTime(text) {
      var re = /(\d{1,2})\s*:\s*(\d{2})/g, m;
      while ((m = re.exec(text))) {
        var h = Number(m[1]), mi = Number(m[2]);
        var after = text.charAt(m.index + m[0].length);
        if (/\d/.test(after)) continue;
        if (h >= 0 && h <= 23 && mi >= 0 && mi <= 59) return pad2(h) + ':' + pad2(mi);
      }
      return null;
    }

    function findDate(text, today) {
      var m = /(20\d{2})\s*[.\-\/년]\s*(\d{1,2})\s*[.\-\/월]\s*(\d{1,2})\s*일?/.exec(text);
      if (m) return safeDate(Number(m[1]), Number(m[2]), Number(m[3]));

      m = /(\d{1,2})\s*월\s*(\d{1,2})\s*일/.exec(text);
      if (m) return resolveYear(Number(m[1]), Number(m[2]), today);

      var re = /(\d{1,2})\s*[\/.]\s*(\d{1,2})/g;
      while ((m = re.exec(text))) {
        var pre = m.index > 0 ? text.charAt(m.index - 1) : '';
        var post = text.charAt(m.index + m[0].length);
        if (/[\d:.,\/\-]/.test(pre)) continue;
        if (/\d/.test(post)) continue;
        var mo = Number(m[1]), d = Number(m[2]);
        if (mo > 12 && d >= 1 && d <= 12) { var swap = mo; mo = d; d = swap; }
        return resolveYear(mo, d, today);
      }
      return null;
    }

    function findAmount(text) {
      var hits = [], m;

      var reWon = /(\d{1,3}(?:,\d{3})+|\d{4,9})\s*원/g;
      while ((m = reWon.exec(text))) {
        var start = m.index;
        if (start > 0 && /[\d,]/.test(text.charAt(start - 1))) continue;
        var value = Number(m[1].replace(/,/g, ''));
        if (!(value > 0)) continue;
        var score = m[1].indexOf(',') >= 0 ? 2 : 0;
        var after = text.slice(start + m[0].length, start + m[0].length + 14);
        if (/일시불|할부/.test(after)) score += 3;
        var before = text.slice(Math.max(0, start - 8), start);
        if (containsAny(before, BAD_AMOUNT_BEFORE)) score -= 12;
        hits.push({ value: value, text: m[0], start: start, score: score });
      }

      if (!hits.length) {
        var reNear = /(\d{1,3}(?:,\d{3})+|\d{4,9})(?=\s*(?:일시불|할부|승인|결제))/g;
        while ((m = reNear.exec(text))) {
          var v2 = Number(m[1].replace(/,/g, ''));
          if (!(v2 > 0)) continue;
          var before2 = text.slice(Math.max(0, m.index - 8), m.index);
          hits.push({
            value: v2, text: m[0], start: m.index,
            score: containsAny(before2, BAD_AMOUNT_BEFORE) ? -12 : 1
          });
        }
      }

      if (!hits.length) {
        var reComma = /(\d{1,3}(?:,\d{3})+)/g;
        while ((m = reComma.exec(text))) {
          var v3 = Number(m[1].replace(/,/g, ''));
          if (!(v3 > 0)) continue;
          var before3 = text.slice(Math.max(0, m.index - 8), m.index);
          hits.push({
            value: v3, text: m[0], start: m.index,
            score: containsAny(before3, BAD_AMOUNT_BEFORE) ? -12 : 0
          });
        }
      }

      if (!hits.length) return null;
      hits.sort(function (a, b) {
        if (b.score !== a.score) return b.score - a.score;
        return a.start - b.start;
      });
      var best = hits[0];
      return best.score > -10 ? best : null;
    }

    function scorePlace(s) {
      if (s.length < 2 || s.length > 32) return -1;
      for (var i = 0; i < ISSUER_SHORT.length; i++) {
        if (ISSUER_SHORT[i].toLowerCase() === s.toLowerCase()) return -1;
      }
      if (s.indexOf('*') >= 0) return -1;
      if ((s.match(/[가-힣A-Za-z]/g) || []).length < 2) return -1;
      if (/^[\d\s]+$/.test(s)) return -1;
      var score = 0;
      if (/[가-힣]/.test(s)) score += 4;
      if (/[A-Za-z]{2,}/.test(s)) score += 2;
      if (!/\d/.test(s)) score += 2; else score -= 1;
      if (s.length >= 3 && s.length <= 20) score += 1;
      if (!/\d/.test(s) && s === s.toUpperCase() && s.length <= 12) score -= 4;
      return score;
    }

    function findPlace(text, amount, time) {
      var lines = text.split('\n').map(function (l) { return l.trim(); }).filter(function (l) { return l; });
      var dateTexts = [];
      var m;
      m = /(20\d{2})\s*[.\-\/년]\s*(\d{1,2})\s*[.\-\/월]\s*(\d{1,2})\s*일?/.exec(text);
      if (m) dateTexts.push(m[0].trim());
      m = /(\d{1,2})\s*월\s*(\d{1,2})\s*일/.exec(text);
      if (m) dateTexts.push(m[0].trim());
      if (!dateTexts.length) {
        m = /(\d{1,2})\s*[\/.]\s*(\d{1,2})/.exec(text);
        if (m) dateTexts.push(m[0].trim());
      }

      var best = '', bestScore = -1e9;
      for (var i = 0; i < lines.length; i++) {
        var line = lines[i];
        var hadMerchantLabel = /^(?:가맹점|사용처|이용처|상호|가맹점명)\s*[:：]?\s*/.test(line);
        var s = line.replace(/^(?:가맹점|사용처|이용처|상호|가맹점명)\s*[:：]?\s*/, '');
        s = s.replace(/\[[^\]\n]{0,28}\]/g, ' ');
        s = s.replace(/\d[\d*]{1,5}(?:-[\d*]{1,6}){2,4}/g, ' ');
        if (amount) s = replaceAll(s, amount.text, ' ');
        if (time) s = replaceAll(s, time, ' ');
        for (var t = 0; t < dateTexts.length; t++) s = replaceAll(s, dateTexts[t], ' ');
        s = s.replace(/[가-힣A-Za-z]{0,4}\*{1,4}[가-힣A-Za-z]{0,4}님?/g, ' ');
        s = s.replace(/\*{2,}/g, ' ');
        s = s.replace(/\d+\s*개월/g, ' ');
        for (var a = 0; a < ISSUERS.length; a++) s = replaceAll(s, ISSUERS[a], ' ');
        for (var b = 0; b < KEYWORDS.length; b++) s = replaceAll(s, KEYWORDS[b], ' ');
        s = s.replace(/\d{4,}/g, ' ');
        s = s.replace(/[,，]/g, ' ');
        s = s.replace(/\s+/g, ' ');
        s = s.replace(/^[\s:·\-|.\/\[\]()*_><]+/, '').replace(/[\s:·\-|.\/\[\]()*_><]+$/, '');

        var score = scorePlace(s);
        if (score < 0) continue;
        if (hadMerchantLabel) score += 6;
        if (score > bestScore || (score === bestScore && s.length > best.length)) {
          best = s;
          bestScore = score;
        }
      }
      return best;
    }

    function parseSms(raw, todayOverride) {
      var today = todayOverride || todayDate();
      var text = normalizeSms(raw);
      var cancelled = text.indexOf('취소') >= 0;
      var amountHit = findAmount(text);
      var time = findTime(text);
      var warning = [];

      var date = findDate(text, today);
      if (!date) {
        warning.push('날짜를 읽지 못해 오늘 날짜로 등록합니다');
        date = today;
      }

      var place = findPlace(text, amountHit, time);
      if (!place) warning.push('사용처를 읽지 못했습니다 — 직접 입력해 주세요');

      var amount = amountHit ? amountHit.value : 0;
      if (amount <= 0) warning.push('금액을 찾지 못했습니다');

      return {
        ok: amount > 0 && !cancelled,
        cancelled: cancelled,
        amount: amount,
        date: date,
        place: place,
        time: time || '',
        warning: warning.join(' / ')
      };
    }

    function parseResult(raw) {
      var p = parseSms(raw);
      var d = p.date;
      return {
        ok: p.ok,
        cancelled: p.cancelled,
        amount: p.amount,
        date: d ? isoOf(d) : null,
        mmdd: d ? mmddOf(d) : '',
        weekday: d ? weekdayKo(d) : '',
        weekend: d ? (d.getDay() === 0 || d.getDay() === 6) : false,
        weekKey: d ? isoOf(mondayOf(d)) : '',
        place: p.place || '',
        time: p.time,
        warning: p.warning,
        today: isoOf(todayDate())
      };
    }

    // ---------------- 다리와 같은 이름의 함수들

    function appReady() { return buildState(); }

    function selectWeek(key) {
      var d = parseIso(key);
      if (d) db.selected = isoOf(mondayOf(d));
      return buildState();
    }

    function shiftWeek(weeks) {
      var d = parseIso(db.selected) || mondayOf(todayDate());
      db.selected = isoOf(addDays(d, 7 * (Number(weeks) || 0)));
      return buildState();
    }

    function goToday() {
      db.selected = isoOf(mondayOf(todayDate()));
      return buildState();
    }

    function setBudget(amount) {
      var v = Math.max(0, Number(amount) || 0);
      weekOrCreate(db.selected).budget = v;
      save();
      return buildState();
    }

    function resetWeek() {
      var w = weekOrCreate(db.selected);
      w.entries = [];
      w.budget = db.defaultBudget;
      w.closed = false;
      w.savedAt = '';
      save();
      return buildState();
    }

    function saveWeek() {
      var w = weekOrCreate(db.selected);
      w.closed = true;
      w.savedAt = isoOf(todayDate());
      save();
      return buildState();
    }

    function startNewWeek() {
      var w = weekOrCreate(db.selected);
      w.closed = true;
      w.savedAt = isoOf(todayDate());
      db.selected = isoOf(addDays(parseIso(db.selected), 7));
      weekOrCreate(db.selected);
      save();
      return buildState();
    }

    function reopenWeek() {
      var w = weekOrCreate(db.selected);
      w.closed = false;
      w.savedAt = '';
      save();
      return buildState();
    }

    function addEntry(dateKey, place, amount, time) {
      var d = parseIso(dateKey);
      var v = Number(amount) || 0;
      if (d && v > 0) {
        addEntryRaw(d, place, v, time);
        db.selected = weekKeyOf(d);
        save();
      }
      return buildState();
    }

    function updateEntry(id, dateKey, place, amount, time) {
      var d = parseIso(dateKey);
      var v = Number(amount) || 0;
      var entry = findEntry(id);
      if (entry && d && v > 0) {
        var oldKey = weekKeyOf(parseIso(entry.date) || d);
        var newKey = weekKeyOf(d);
        if (oldKey !== newKey) {
          var old = weekOrNull(oldKey);
          if (old && old.entries) {
            old.entries = old.entries.filter(function (e) { return e.id !== id; });
          }
        }
        entry.date = isoOf(d);
        entry.place = String(place || '').trim();
        entry.amount = v;
        entry.time = String(time || '');
        var target = weekOrCreate(newKey);
        if (!target.entries.some(function (e) { return e.id === id; })) target.entries.push(entry);
        db.selected = newKey;
        save();
      }
      return buildState();
    }

    function deleteEntry(id) {
      for (var key in db.weeks) {
        if (!Object.prototype.hasOwnProperty.call(db.weeks, key)) continue;
        var list = db.weeks[key].entries || [];
        var idx = -1;
        for (var i = 0; i < list.length; i++) if (list[i].id === id) { idx = i; break; }
        if (idx >= 0) {
          list.splice(idx, 1);
          save();
          break;
        }
      }
      return buildState();
    }

    function removeReceipt(entryId, file) {
      var entry = findEntry(entryId);
      if (entry && entry.receipts) {
        entry.receipts = entry.receipts.filter(function (r) { return r.file !== file; });
        save();
      }
      return buildState();
    }

    function parseSmsBridge(text) { return parseResult(text); }

    load();

    return {
      appReady: appReady,
      getState: appReady,
      selectWeek: selectWeek,
      shiftWeek: shiftWeek,
      goToday: goToday,
      setBudget: setBudget,
      resetWeek: resetWeek,
      saveWeek: saveWeek,
      startNewWeek: startNewWeek,
      reopenWeek: reopenWeek,
      addEntry: addEntry,
      updateEntry: updateEntry,
      deleteEntry: deleteEntry,
      removeReceipt: removeReceipt,
      parseSms: parseSmsBridge,
      debugParseSms: parseSms
    };
  })();

  function localCall(name, args) {
    var fn = Local[name];
    if (typeof fn !== 'function') return null;
    try {
      return fn.apply(Local, args || []);
    } catch (e) {
      console.error('local ' + name, e);
      return null;
    }
  }

  // 테스트에서 JS 파서를 직접 확인할 수 있게 열어 둔다 (앱 동작에는 영향 없음)
  window.__corpcardLocal = Local;

  // ------------------------------------------------------------ 숫자·문자

  function num(n) {
    return Number(n || 0).toLocaleString('ko-KR');
  }

  function won(n) {
    var v = Number(n || 0);
    return (v < 0 ? '-' : '') + Math.abs(v).toLocaleString('ko-KR') + '원';
  }

  function wonShort(n) {
    var v = Number(n || 0);
    if (Math.abs(v) >= 10000 && v % 1000 === 0) {
      return (v / 10000) + '만원';
    }
    return won(v);
  }

  function esc(s) {
    return String(s == null ? '' : s)
      .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
  }

  function digits(s) {
    return String(s || '').replace(/[^\d]/g, '');
  }

  function toast(msg) {
    toastEl.textContent = msg;
    toastEl.hidden = false;
    clearTimeout(toastTimer);
    toastTimer = setTimeout(function () { toastEl.hidden = true; }, 2200);
  }

  function receiptLabel(r) {
    if (r.label) return r.label;
    if (r.name) return r.name;
    return r.kind === 'pdf' ? '영수증.pdf' : '영수증 사진';
  }

  // ------------------------------------------------------------ 요약 카드

  function todayDay() {
    if (!state) return null;
    var days = state.week.days || [];
    for (var i = 0; i < days.length; i++) if (days[i].isToday) return days[i];
    return null;
  }

  function summaryHtml() {
    var w = state.week;
    var over = w.remain < 0;
    var d = todayDay();
    var pct = Math.max(3, Math.min(100, w.percent || 0));

    var note;
    if (over) {
      note = '예산보다 ' + won(-w.remain) + ' 더 썼습니다';
    } else if (w.relation === 'past') {
      note = w.closed ? '보관한 주 — 언제든 다시 열어 볼 수 있습니다' : '지난 주에 쓴 내역입니다';
    } else if (w.relation === 'future') {
      note = '다음 주에 쓸 수 있는 예산입니다';
    } else if (w.daysLeft > 0) {
      note = '남은 평일 ' + w.daysLeft + '일 · 하루 ' + won(w.perDayLeft) + '씩';
    } else {
      note = '이번 주 평일이 모두 지났습니다';
    }

    var todayLine;
    if (w.todayInWeek && d) {
      var good = w.todayRemain >= 0;
      todayLine =
        '<div class="today-line">' +
          '<div class="tl-main">' +
            '<div class="tl-title">오늘 ' + won(w.todaySpent) + '</div>' +
            '<div class="tl-sub">하루 기준 ' + won(w.todayBase) + '</div>' +
          '</div>' +
          '<span class="pill ' + (good ? 'good' : 'bad') + '">' +
            (good ? won(w.todayRemain) + ' 남음' : won(-w.todayRemain) + ' 초과') +
          '</span>' +
        '</div>';
    } else {
      var relText = w.relation === 'past'
        ? (w.closed ? '보관한 주 기록' : '지난 주 기록')
        : (w.relation === 'future' ? '다음 주 예정' : '남은 평일 ' + w.daysLeft + '일');
      todayLine =
        '<div class="today-line">' +
          '<div class="tl-main">' +
            '<div class="tl-title">하루 기준 ' + won(w.todayBase) + '</div>' +
            '<div class="tl-sub">' + esc(relText) + '</div>' +
          '</div>' +
          (w.relation === 'current' ? '' : '<button class="pill neutral" data-act="today">이번 주로 →</button>') +
        '</div>';
    }

    return '' +
      '<section class="card summary">' +
        '<div class="week-nav">' +
          '<button class="nav-btn" data-act="prev" aria-label="이전 주">‹</button>' +
          '<div class="week-center">' +
            '<div class="week-range">' + esc(w.range) + '</div>' +
            '<span class="week-badge ' + (w.badge === '이번 주' ? '' : 'other') + '">' + esc(w.badge) + '</span>' +
            (w.closed ? '<span class="week-badge saved">보관됨</span>' : '') +
          '</div>' +
          '<button class="nav-btn" data-act="next" aria-label="다음 주">›</button>' +
        '</div>' +

        '<div class="remain-block">' +
          '<div class="remain-label">' + (over ? '초과 사용' : '남은 잔액') + '</div>' +
          '<div class="remain-amount ' + (over ? 'over' : '') + '">' + won(w.remain) + '</div>' +
          '<div class="remain-note">' + esc(note) + '</div>' +
        '</div>' +

        '<div class="bar"><div class="bar-fill ' + (over ? 'over' : '') + '" style="width:' + pct + '%"></div></div>' +
        '<div class="bar-meta"><span>' + (w.percent || 0) + '% 사용</span><span>' + (w.entryCount || 0) + '건 · 영수증 ' + (w.receiptCount || 0) + '장</span></div>' +

        '<div class="cells">' +
          '<button class="cell" data-act="budget" style="text-align:left">' +
            '<div class="cell-label">총 예산</div>' +
            '<div class="cell-value small">' + won(w.budget) + '</div>' +
          '</button>' +
          '<div class="cell">' +
            '<div class="cell-label">사용 금액</div>' +
            '<div class="cell-value small">' + won(w.spent) + '</div>' +
          '</div>' +
        '</div>' +

        todayLine +

        '<div class="sum-btns">' +
          '<button class="ghost-btn" data-act="budget">예산 수정</button>' +
          '<button class="ghost-btn" data-act="' + (w.closed ? 'reopen' : 'saveWeek') + '">' +
            (w.closed ? '보관 취소' : '이번 주 보관') + '</button>' +
        '</div>' +
        '<div class="sum-sub-btns">' +
          '<button class="link-btn" data-act="newWeek">새 주 시작</button>' +
          '<button class="link-btn danger" data-act="reset">이번 주 내용 비우기</button>' +
        '</div>' +
      '</section>';
  }

  // ------------------------------------------------------------ 내보내기(경리 제출)

  function exportCardHtml(key) {
    var w = state.week;
    var sameWeek = !key || key === w.key;
    var receipts = sameWeek ? (w.receiptCount || 0) : null;
    var target = sameWeek ? w.key : key;
    return '' +
      '<section class="card export">' +
        '<div class="section-head">' +
          '<div class="section-title">경리에게 제출</div>' +
          '<div class="section-meta">' + (receipts === null ? '' : '영수증 ' + receipts + '장') + '</div>' +
        '</div>' +
        '<div class="exp-btns">' +
          '<button class="exp-btn zip" data-act="exportZip" data-key="' + esc(target) + '">' +
            '<span class="exp-ico">🗂️</span>' +
            '<span class="exp-text">' +
              '<span class="exp-label">영수증만 ZIP 내보내기</span>' +
              '<span class="exp-sub">사진·파일 원본 그대로 한 파일로</span>' +
            '</span>' +
          '</button>' +
          '<button class="exp-btn pdf" data-act="exportPdf" data-key="' + esc(target) + '">' +
            '<span class="exp-ico">📄</span>' +
            '<span class="exp-text">' +
              '<span class="exp-label">사용내역 PDF 저장</span>' +
              '<span class="exp-sub">내역표만 · 영수증 함께</span>' +
            '</span>' +
          '</button>' +
        '</div>' +
        '<p class="exp-hint">금요일엔 이 두 개만 뽑아 보내면 됩니다</p>' +
      '</section>';
  }

  function exportTailHtml(key) {
    var target = key || state.week.key;
    return '' +
      '<div class="export-tail">' +
        '<button class="tail-btn" data-act="exportZip" data-key="' + esc(target) + '">🗂️ 영수증 ZIP</button>' +
        '<button class="tail-btn" data-act="exportPdf" data-key="' + esc(target) + '">📄 사용내역 PDF</button>' +
      '</div>';
  }

  // ------------------------------------------------------------ 영수증 줄

  function receiptThumbHtml(e, r) {
    var label = receiptLabel(r);
    if (r.kind === 'pdf') {
      return '<button class="rchip" data-act="viewReceipt" data-id="' + esc(e.id) + '" data-file="' + esc(r.file) +
        '" data-kind="pdf" data-name="' + esc(label) + '" title="' + esc(label) + '">' +
        '<span class="rchip-ico">📄</span><span class="rchip-name">' + esc(label) + '</span>' +
        '</button>';
    }
    var src = r.thumb || r.url || '';
    return '<button class="rthumb" data-act="viewReceipt" data-id="' + esc(e.id) + '" data-file="' + esc(r.file) +
      '" data-kind="image" data-name="' + esc(label) + '" aria-label="영수증 크게 보기">' +
      (src
        ? '<img src="' + esc(src) + '" data-file="' + esc(r.file) + '" data-thumb="1" alt="">'
        : '<span class="rthumb-empty">🧾</span>') +
      '</button>';
  }

  function receiptsStripHtml(e) {
    var list = e.receipts || [];
    var items = list.map(function (r) { return receiptThumbHtml(e, r); }).join('');
    return '' +
      '<div class="receipt-strip">' +
        (items ? '<div class="rstrip-items">' + items + '</div>' : '') +
        '<button class="receipt-add" data-act="addReceipt" data-id="' + esc(e.id) + '">' +
          (list.length ? '+ 영수증 추가' : '+ 영수증(스캔/파일)') +
        '</button>' +
      '</div>';
  }

  // ------------------------------------------------------------ 요일 카드

  function entryHtml(e) {
    var meta = [];
    if (e.time) meta.push(e.time);
    if (e.weekend) meta.push(e.mmdd + '(' + e.weekday + ') 결제');
    var badge = (e.receipts && e.receipts.length) ? '<span class="entry-shot">🧾 ' + e.receipts.length + '</span>' : '';
    return '' +
      '<div class="entry-block">' +
        '<button class="entry" data-act="edit" data-id="' + esc(e.id) + '">' +
          '<span class="entry-main">' +
            '<span class="entry-place">' + (e.place ? esc(e.place) : '사용처 미입력') + badge + '</span>' +
            '<span class="entry-meta">' + esc(meta.join(' · ')) + '</span>' +
          '</span>' +
          '<span class="entry-amount">' + won(e.amount) + '</span>' +
        '</button>' +
        receiptsStripHtml(e) +
      '</div>';
  }

  function dayHtml(d) {
    var wdClass = d.weekday === '월' ? 'mon' : (d.weekday === '금' ? 'fri' : '');
    var entries = (d.entries || []).map(entryHtml).join('');
    var addMini = '<button class="add-mini" data-act="add" data-date="' + esc(d.date) + '" aria-label="내역 추가">+</button>';
    return '' +
      '<section class="card day">' +
        '<div class="day-head">' +
          '<span class="wd ' + wdClass + '">' + esc(d.weekday) + '</span>' +
          '<span class="day-date">' + esc(d.mmdd) + '</span>' +
          (d.isToday ? '<span class="today-chip">오늘</span>' : '') +
          '<span class="day-sub ' + (d.spent ? '' : 'zero') + '">' + won(d.spent) + '</span>' +
          (entries ? '' : addMini) +
        '</div>' +
        (entries
          ? '<div class="entries">' + entries + '</div>' +
            '<button class="add-btn" data-act="add" data-date="' + esc(d.date) + '">+ 내역 추가</button>'
          : '') +
      '</section>';
  }

  function daysHtml() {
    var w = state.week;
    var count = (w.days || []).reduce(function (n, d) { return n + (d.entries || []).length; }, 0);
    return '' +
      '<div class="section-head">' +
        '<div class="section-title">월~금 사용 내역</div>' +
        '<div class="section-meta">' + count + '건 · ' + won(w.spent) + '</div>' +
      '</div>' +
      (w.days || []).map(dayHtml).join('') +
      exportTailHtml(w.key);
  }

  // ------------------------------------------------------------ 지난 내역

  function historyHtml() {
    var list = state.history || [];
    var head = '' +
      '<div class="section-head">' +
        '<div class="section-title">지난 내역</div>' +
        '<div class="section-meta">' + (list.length ? list.length + '주' : '') + '</div>' +
      '</div>';

    if (!list.length) {
      return head +
        '<section class="card empty-history">' +
          '<div class="eh-title">아직 지난 내역이 없습니다</div>' +
          '<div class="eh-desc">주가 바뀌어도 내역은 사라지지 않고 여기에 쌓입니다. 초기화하지 않아도 됩니다.</div>' +
        '</section>';
    }

    var cards = list.map(function (h) {
      var over = h.remain < 0;
      return '' +
        '<section class="card hist">' +
          '<button class="hist-main" data-act="openWeek" data-key="' + esc(h.key) + '">' +
            '<div class="hist-top">' +
              '<span class="hist-range">' + esc(h.range) + '</span>' +
              '<span class="week-badge ' + (h.badge === '이번 주' ? '' : 'other') + '">' + esc(h.badge) + '</span>' +
              (h.closed ? '<span class="week-badge saved">보관</span>' : '') +
            '</div>' +
            '<div class="hist-nums">' +
              '<span class="hist-spent">' + won(h.spent) + '</span>' +
              '<span class="hist-remain ' + (over ? 'over' : '') + '">' +
                (over ? '초과 ' + won(-h.remain) : '잔액 ' + won(h.remain)) + '</span>' +
            '</div>' +
            '<div class="hist-meta">' + h.count + '건 · 영수증 ' + h.receiptCount + '장 · 예산 ' + won(h.budget) + '</div>' +
          '</button>' +
          '<div class="hist-btns">' +
            '<button class="tail-btn" data-act="exportZip" data-key="' + esc(h.key) + '">🗂️ 영수증 ZIP</button>' +
            '<button class="tail-btn" data-act="exportPdf" data-key="' + esc(h.key) + '">📄 사용내역 PDF</button>' +
            '<button class="tail-btn open" data-act="openWeek" data-key="' + esc(h.key) + '">열기</button>' +
          '</div>' +
        '</section>';
    }).join('');

    return head + cards;
  }

  function modeNoteHtml() {
    if (MODE !== 'local') return '';
    var detail = bridgeError ? ' (' + bridgeError.slice(0, 60) + ')' : '';
    return '<div class="mode-note" title="' + esc(bridgeError) + '">' +
      '기기 저장 모드 — 앱 연결이 없어 이 브라우저에만 기록합니다' + esc(detail) + '</div>';
  }

  function syncTabs() {
    var tabWeek = document.getElementById('tabWeek');
    var tabHist = document.getElementById('tabHistory');
    var count = document.getElementById('histCount');
    if (!tabWeek || !tabHist) return;
    tabWeek.classList.toggle('active', view === 'week');
    tabHist.classList.toggle('active', view === 'history');
    document.body.classList.toggle('history-view', view === 'history');
    var n = (state && state.history) ? state.history.length : 0;
    if (count) {
      count.textContent = n ? String(n) : '';
      count.hidden = !n;
    }
  }

  function render() {
    if (!state) return;
    var y = window.scrollY;
    appEl.innerHTML = modeNoteHtml() + (view === 'history'
      ? historyHtml()
      : summaryHtml() + exportCardHtml(state.week.key) + daysHtml());
    syncTabs();
    window.scrollTo(0, y);
  }

  // ------------------------------------------------------------ 시트 공통

  function openSheet(inner) {
    sheetRoot.innerHTML = '<div class="overlay"><div class="sheet">' + inner + '</div></div>';
    var area = sheetRoot.querySelector('.sms-area');
    if (area) area.focus();
  }

  function closeSheet() {
    sheetRoot.innerHTML = '';
  }

  function findDay(dateKey) {
    var days = (state && state.week.days) || [];
    for (var i = 0; i < days.length; i++) if (days[i].date === dateKey) return days[i];
    return null;
  }

  function findEntry(id) {
    var days = (state && state.week.days) || [];
    for (var i = 0; i < days.length; i++) {
      var list = days[i].entries || [];
      for (var j = 0; j < list.length; j++) if (list[j].id === id) return list[j];
    }
    return null;
  }

  // ------------------------------------------------------------ 문자 등록

  function smsSheet(text) {
    openSheet('' +
      '<div class="sheet-grip"></div>' +
      '<div class="sheet-title">카드 승인 문자 등록</div>' +
      '<div class="sheet-desc">승인 문자를 그대로 붙여넣으면 날짜·사용처·금액을 자동으로 읽습니다.</div>' +
      '<textarea id="smsText" class="sms-area" placeholder="[Web발신]\nMY COMPANY 1234 승인\n홍*동님\n11/30 08:32\n20,000원 일시불\n뚱이한우국밥">' + esc(text || '') + '</textarea>' +
      '<div class="row-btns">' +
        '<button class="ghost-btn" data-act="paste">📋 붙여넣기</button>' +
        '<button class="ghost-btn" data-act="clearSms">지우기</button>' +
      '</div>' +
      '<div class="sheet-btns"><button class="solid-btn" data-act="analyze">문자 분석</button></div>');
  }

  function analyzeSms() {
    var area = document.getElementById('smsText');
    var text = area ? area.value.trim() : '';
    if (!text) { toast('문자를 붙여넣어 주세요'); return; }
    var r = call('parseSms', [text]);
    if (!r) { toast('분석할 수 없습니다'); return; }
    parsedSheet(r, text);
  }

  function parsedSheet(r, text) {
    var disabled = r.cancelled || r.amount <= 0;
    var warn = r.warning ?
      '<div class="warn' + (r.cancelled ? ' bad' : '') + '">' + esc(r.warning) + '</div>' : '';
    var cancelledWarn = r.cancelled ? '<div class="warn bad">취소 문자입니다. 등록하지 않습니다.</div>' : '';
    var weekendWarn = (r.weekend && !r.cancelled) ?
      '<div class="warn">주말 결제라 그 주 금요일 칸에 함께 표시됩니다.</div>' : '';
    var dateVal = r.date || '';

    openSheet('' +
      '<div class="sheet-grip"></div>' +
      '<div class="sheet-title">이렇게 등록할까요?</div>' +
      '<div class="result-card">' +
        '<div class="result-top">' +
          '<span class="result-amount">' + won(r.amount) + '</span>' +
          (r.date ? '<span class="pill good">' + esc(r.mmdd) + ' (' + esc(r.weekday) + ')</span>' : '') +
        '</div>' +
        '<div class="result-place">' + (r.place ? esc(r.place) : '사용처를 직접 입력해 주세요') + '</div>' +
      '</div>' +
      cancelledWarn + warn + weekendWarn +
      '<div class="field"><div class="field-label">사용처</div>' +
        '<input id="pPlace" class="input" value="' + esc(r.place) + '" placeholder="예: 뚱이한우국밥"></div>' +
      '<div class="field-2">' +
        '<div class="field"><div class="field-label">금액(원)</div>' +
          '<input id="pAmount" class="input amount-input" inputmode="numeric" value="' + num(r.amount) + '"></div>' +
        '<div class="field"><div class="field-label">날짜</div>' +
          '<input id="pDate" class="input" type="date" value="' + esc(dateVal) + '"></div>' +
      '</div>' +
      '<div class="sheet-btns">' +
        (disabled
          ? '<button class="ghost-btn" data-act="closeSheet">닫기</button>'
          : '<button class="solid-btn" data-act="register" data-time="' + esc(r.time) + '">등록</button>' +
            '<button class="ghost-btn" data-act="backToSms">다시 붙여넣기</button>') +
      '</div>');

    var amountInput = document.getElementById('pAmount');
    if (amountInput) {
      amountInput.addEventListener('input', function () {
        var v = digits(amountInput.value);
        amountInput.value = v ? Number(v).toLocaleString('ko-KR') : '';
      });
    }
    window.__lastSms = text;
  }

  function registerParsed(btn) {
    var place = document.getElementById('pPlace').value.trim();
    var amount = Number(digits(document.getElementById('pAmount').value));
    var date = document.getElementById('pDate').value;
    if (!date) { toast('날짜를 골라 주세요'); return; }
    if (!amount) { toast('금액을 입력해 주세요'); return; }
    var view2 = call('addEntry', [date, place, amount, btn.getAttribute('data-time') || '']);
    if (view2) {
      view = 'week';
      applyState(view2);
      closeSheet();
      toast('등록 완료 · 남은 잔액 ' + won(view2.week.remain));
    } else {
      toast('등록하지 못했습니다');
    }
  }

  // ------------------------------------------------------------ 내역 추가·수정·직접 입력

  function todayInShownWeek() {
    if (!state) return null;
    var w = state.week;
    var t = isoOf(todayDate());
    return (t >= w.monday && t <= w.friday) ? t : null;
  }

  function manualSheet() {
    if (!state) { toast('잠시 후 다시 눌러 주세요'); return; }
    // 하단 '직접 입력' — 오늘이 이 주 평일이면 오늘, 아니면 그 주 월요일
    entrySheet(null, todayInShownWeek() || state.week.monday, '직접 입력');
  }

  function entrySheet(entry, dateKey, titleOverride) {
    var editing = !!entry;
    var w = state.week;
    var date = editing ? entry.date : (dateKey || w.days[0].date);
    var amount = editing ? entry.amount : 0;
    var minDate = w.monday;
    var maxDate = w.friday;
    if (editing) { minDate = ''; maxDate = ''; }

    openSheet('' +
      '<div class="sheet-grip"></div>' +
      '<div class="sheet-title">' + esc(titleOverride || (editing ? '내역 수정' : '내역 추가')) + '</div>' +
      '<div class="sheet-desc">' + (editing
        ? '금액이나 사용처를 고쳐 저장하세요.'
        : '이번 주 ' + esc(w.range) + ' 안에서 고를 수 있습니다.') + '</div>' +
      '<div class="field"><div class="field-label">사용처</div>' +
        '<input id="fPlace" class="input" value="' + esc(editing ? entry.place : '') + '" placeholder="예: 뚱이한우국밥"></div>' +
      '<div class="field-2">' +
        '<div class="field"><div class="field-label">금액(원)</div>' +
          '<input id="fAmount" class="input amount-input" inputmode="numeric" value="' + (amount ? num(amount) : '') + '" placeholder="0"></div>' +
        '<div class="field"><div class="field-label">날짜</div>' +
          '<input id="fDate" class="input" type="date" value="' + esc(date) + '"' +
          (minDate ? ' min="' + minDate + '" max="' + maxDate + '"' : '') + '></div>' +
      '</div>' +
      (editing
        ? '<div class="sheet-section-title">영수증</div>' + receiptsStripHtml(entry)
        : '') +
      '<div class="sheet-btns">' +
        '<button class="solid-btn" data-act="saveEntry"' +
          (editing ? ' data-id="' + esc(entry.id) + '" data-time="' + esc(entry.time || '') + '"' : '') + '>' +
          (editing ? '저장' : '추가') + '</button>' +
        (editing ? '<button class="ghost-btn danger" data-act="askDelete" data-id="' + esc(entry.id) + '">삭제</button>' : '') +
      '</div>');

    var amountInput = document.getElementById('fAmount');
    amountInput.addEventListener('input', function () {
      var v = digits(amountInput.value);
      amountInput.value = v ? Number(v).toLocaleString('ko-KR') : '';
    });
  }

  function saveEntry(btn) {
    var place = document.getElementById('fPlace').value.trim();
    var amount = Number(digits(document.getElementById('fAmount').value));
    var date = document.getElementById('fDate').value;
    if (!date) { toast('날짜를 골라 주세요'); return; }
    if (!amount) { toast('금액을 입력해 주세요'); return; }
    var id = btn.getAttribute('data-id');
    var time = btn.getAttribute('data-time') || '';
    var view2 = id
      ? call('updateEntry', [id, date, place, amount, time])
      : call('addEntry', [date, place, amount, time]);
    if (view2) {
      view = 'week';
      applyState(view2);
      closeSheet();
      toast(id ? '수정했습니다' : '추가했습니다 · 남은 잔액 ' + won(view2.week.remain));
    } else {
      toast('저장하지 못했습니다');
    }
  }

  function askDelete(id) {
    openSheet('' +
      '<div class="sheet-grip"></div>' +
      '<div class="sheet-title">내역을 지울까요?</div>' +
      '<div class="sheet-desc">붙여 둔 영수증도 함께 지워집니다. 되돌릴 수 없습니다.</div>' +
      '<div class="sheet-btns">' +
        '<button class="solid-btn" data-act="doDelete" data-id="' + esc(id) + '" style="background:linear-gradient(135deg,#F04438,#D92D20)">삭제</button>' +
        '<button class="ghost-btn" data-act="closeSheet">취소</button>' +
      '</div>');
  }

  // ------------------------------------------------------------ 영수증

  function receiptSourceSheet(entryId) {
    openSheet('' +
      '<div class="sheet-grip"></div>' +
      '<div class="sheet-title">영수증 넣기</div>' +
      '<div class="sheet-desc">찍은 사진과 고른 파일은 <b>원본 그대로</b> 보관됩니다.</div>' +
      '<div class="source-btns">' +
        '<button class="source-btn" data-act="scanReceipt" data-id="' + esc(entryId) + '">' +
          '<span class="source-ico">📷</span>' +
          '<span class="source-text"><b>영수증 스캔</b><span>카메라로 바로 찍기</span></span>' +
        '</button>' +
        '<button class="source-btn" data-act="pickReceipt" data-id="' + esc(entryId) + '">' +
          '<span class="source-ico">📁</span>' +
          '<span class="source-text"><b>사진·파일 선택</b><span>갤러리 사진, PDF 영수증</span></span>' +
        '</button>' +
      '</div>' +
      '<div class="sheet-btns"><button class="ghost-btn" data-act="closeSheet">취소</button></div>');
  }

  function scanReceipt(entryId) {
    if (MODE !== 'bridge') { toast('앱에서만 카메라로 찍을 수 있습니다'); return; }
    closeSheet();
    try {
      callBridge('captureReceipt', [entryId]);
      toast('카메라를 여는 중…');
    } catch (e) {
      toast('카메라를 열지 못했습니다');
    }
  }

  function pickReceipt(entryId) {
    if (MODE !== 'bridge') { toast('앱에서만 사진·파일을 고를 수 있습니다'); return; }
    closeSheet();
    try {
      callBridge('pickReceipts', [entryId]);
      toast('사진·파일을 고르는 중…');
    } catch (e) {
      toast('파일을 열지 못했습니다');
    }
  }

  function viewReceipt(el) {
    var file = el.getAttribute('data-file');
    var kind = el.getAttribute('data-kind');
    var name = el.getAttribute('data-name') || '영수증';
    var entryId = el.getAttribute('data-id');
    var entry = findEntry(entryId);
    var receipt = null;
    if (entry && entry.receipts) {
      for (var i = 0; i < entry.receipts.length; i++) if (entry.receipts[i].file === file) receipt = entry.receipts[i];
    }

    if (kind === 'pdf') {
      openSheet('' +
        '<div class="sheet-grip"></div>' +
        '<div class="sheet-title">PDF 영수증</div>' +
        '<div class="pdf-card"><span class="pdf-ico">📄</span><span class="pdf-name">' + esc(receiptLabel(receipt || { file: file, name: name, kind: 'pdf' })) + '</span></div>' +
        '<div class="sheet-btns">' +
          '<button class="solid-btn" data-act="openReceiptPdf" data-file="' + esc(file) + '">PDF 열기</button>' +
          '<button class="ghost-btn danger" data-act="askDeleteReceipt" data-id="' + esc(entryId) + '" data-file="' + esc(file) + '">삭제</button>' +
          '<button class="ghost-btn" data-act="closeSheet">닫기</button>' +
        '</div>');
      return;
    }

    var url = (receipt && (receipt.url || receipt.thumb)) || '';
    openSheet('' +
      '<div class="sheet-grip"></div>' +
      '<div class="sheet-title">영수증</div>' +
      (url
        ? '<div class="viewer"><img class="viewer-img" src="' + esc(url) + '" data-file="' + esc(file) + '" data-thumb="0" alt="영수증"></div>'
        : '<div class="warn">사진을 불러오지 못했습니다.</div>') +
      '<div class="viewer-caption">' + esc(name) + '</div>' +
      '<div class="sheet-btns">' +
        '<button class="ghost-btn danger" data-act="askDeleteReceipt" data-id="' + esc(entryId) + '" data-file="' + esc(file) + '">삭제</button>' +
        '<button class="ghost-btn" data-act="closeSheet">닫기</button>' +
      '</div>');
  }

  function askDeleteReceipt(entryId, file) {
    openSheet('' +
      '<div class="sheet-grip"></div>' +
      '<div class="sheet-title">영수증을 지울까요?</div>' +
      '<div class="sheet-desc">보관한 파일이 지워집니다. 되돌릴 수 없습니다.</div>' +
      '<div class="sheet-btns">' +
        '<button class="solid-btn" data-act="doDeleteReceipt" data-id="' + esc(entryId) + '" data-file="' + esc(file) + '" style="background:linear-gradient(135deg,#F04438,#D92D20)">삭제</button>' +
        '<button class="ghost-btn" data-act="closeSheet">취소</button>' +
      '</div>');
  }

  // ------------------------------------------------------------ 내보내기 흐름

  function weekRangeOf(key) {
    if (!state) return '';
    if (!key || key === state.week.key) return state.week.range;
    var list = state.history || [];
    for (var i = 0; i < list.length; i++) if (list[i].key === key) return list[i].range;
    return '';
  }

  function exportZip(key) {
    var target = key || state.week.key;
    var r = call('createReceiptZip', [target]);
    if (!r) { toast('앱에서만 내보낼 수 있습니다'); return; }
    if (!r.ok) { toast(r.message || '영수증을 내보내지 못했습니다'); return; }
    openSheet('' +
      '<div class="sheet-grip"></div>' +
      '<div class="sheet-title">영수증 ZIP 이 만들어졌습니다</div>' +
      '<div class="result-card">' +
        '<div class="result-top"><span class="result-amount">' + r.count + '장</span>' +
          '<span class="pill good">' + esc(r.sizeLabel) + '</span></div>' +
        '<div class="result-place">' + esc(r.name) + '</div>' +
      '</div>' +
      '<div class="sheet-desc">' + esc(weekRangeOf(target)) + ' · 경리에게 그대로 보내면 됩니다</div>' +
      '<div class="sheet-btns">' +
        '<button class="solid-btn" data-act="saveExport" data-name="' + esc(r.name) + '" data-kind="zip">폰에 저장</button>' +
        '<button class="ghost-btn" data-act="shareExport" data-name="' + esc(r.name) + '" data-kind="zip">공유</button>' +
        '<button class="ghost-btn" data-act="closeSheet">닫기</button>' +
      '</div>');
  }

  function exportPdfSheet(key) {
    var target = key || state.week.key;
    openSheet('' +
      '<div class="sheet-grip"></div>' +
      '<div class="sheet-title">사용내역 PDF</div>' +
      '<div class="sheet-desc">회사 제출용 A4 정산표입니다. 영수증 사진을 함께 넣을 수 있습니다.</div>' +
      '<div class="opt-list">' +
        '<button class="opt" data-act="pickPdfMode" data-include="0">' +
          '<span class="opt-mark"></span>' +
          '<span class="opt-text"><b>내역표만</b><span>월~금 사용내역·예산·잔액 정산표</span></span>' +
        '</button>' +
        '<button class="opt" data-act="pickPdfMode" data-include="1">' +
          '<span class="opt-mark"></span>' +
          '<span class="opt-text"><b>영수증 함께</b><span>정산표 + 영수증 사진 모음</span></span>' +
        '</button>' +
      '</div>' +
      '<div class="sheet-btns">' +
        '<button class="solid-btn" data-act="makePdf" data-key="' + esc(target) + '">PDF 만들기</button>' +
        '<button class="ghost-btn" data-act="closeSheet">취소</button>' +
      '</div>');
    syncPdfOptions();
  }

  function syncPdfOptions() {
    var opts = sheetRoot.querySelectorAll('.opt');
    for (var i = 0; i < opts.length; i++) {
      var include = opts[i].getAttribute('data-include') === '1';
      opts[i].classList.toggle('on', include === pdfInclude);
    }
  }

  function makePdf(btn) {
    var target = btn.getAttribute('data-key');
    var r = call('createWeekPdf', [target, pdfInclude]);
    if (!r) { toast('앱에서만 만들 수 있습니다'); return; }
    if (!r.ok) { toast(r.message || 'PDF 를 만들지 못했습니다'); return; }
    openSheet('' +
      '<div class="sheet-grip"></div>' +
      '<div class="sheet-title">사용내역 PDF 가 만들어졌습니다</div>' +
      '<div class="result-card">' +
        '<div class="result-top"><span class="result-amount">' + r.pages + '쪽</span>' +
          '<span class="pill good">' + esc(r.sizeLabel) + '</span></div>' +
        '<div class="result-place">' + esc(r.name) + '</div>' +
        '<div class="result-meta">' + (r.includeReceipts ? '영수증 포함 · ' : '내역표만 · ') +
          '내역 ' + r.entries + '건' + (r.includeReceipts ? ' · 사진 ' + r.receipts + '장' : '') + '</div>' +
      '</div>' +
      '<div class="sheet-btns">' +
        '<button class="solid-btn" data-act="saveExport" data-name="' + esc(r.name) + '" data-kind="pdf">폰에 저장</button>' +
        '<button class="ghost-btn" data-act="shareExport" data-name="' + esc(r.name) + '" data-kind="pdf">공유</button>' +
        '<button class="ghost-btn" data-act="closeSheet">닫기</button>' +
      '</div>');
  }

  // ------------------------------------------------------------ 예산·보관·초기화

  function budgetSheet() {
    var w = state.week;
    var presets = [100000, 120000, 150000, 200000];
    openSheet('' +
      '<div class="sheet-grip"></div>' +
      '<div class="sheet-title">주간 예산</div>' +
      '<div class="sheet-desc">' + esc(w.range) + ' 주의 총 예산입니다. 하루 기준은 예산을 5로 나눠 자동 계산합니다.</div>' +
      '<div class="field"><div class="field-label">총 예산(원)</div>' +
        '<input id="fBudget" class="input amount-input" inputmode="numeric" value="' + num(w.budget) + '"></div>' +
      '<div class="chips">' + presets.map(function (p) {
        return '<button class="chip" data-act="pickBudget" data-v="' + p + '">' + wonShort(p) + '</button>';
      }).join('') + '</div>' +
      '<div class="sheet-btns"><button class="solid-btn" data-act="saveBudget">저장</button>' +
      '<button class="ghost-btn" data-act="closeSheet">취소</button></div>');

    var input = document.getElementById('fBudget');
    input.addEventListener('input', function () {
      var v = digits(input.value);
      input.value = v ? Number(v).toLocaleString('ko-KR') : '';
    });
  }

  function saveBudget() {
    var input = document.getElementById('fBudget');
    var amount = Number(digits(input ? input.value : ''));
    if (!amount) { toast('예산을 입력해 주세요'); return; }
    var view2 = call('setBudget', [amount]);
    if (view2) {
      applyState(view2);
      closeSheet();
      toast('주간 예산을 ' + won(amount) + '으로 바꿨습니다');
    } else {
      toast('저장하지 못했습니다');
    }
  }

  function confirmNewWeek() {
    var w = state.week;
    openSheet('' +
      '<div class="sheet-grip"></div>' +
      '<div class="sheet-title">새 주를 시작할까요?</div>' +
      '<div class="sheet-desc">이번 주(' + esc(w.range) + ') 내역은 <b>보관</b>되어 지난 내역에서 그대로 볼 수 있습니다. 다음 주가 기본 예산으로 시작합니다.</div>' +
      '<div class="sheet-btns">' +
        '<button class="solid-btn" data-act="doNewWeek">새 주 시작</button>' +
        '<button class="ghost-btn" data-act="closeSheet">취소</button>' +
      '</div>');
  }

  function confirmReset() {
    var w = state.week;
    var count = (w.days || []).reduce(function (n, d) { return n + (d.entries || []).length; }, 0);
    openSheet('' +
      '<div class="sheet-grip"></div>' +
      '<div class="sheet-title">' + esc(w.range) + ' 주 내용을 비울까요?</div>' +
      '<div class="sheet-desc">내역 ' + count + '건과 붙인 영수증 ' + (w.receiptCount || 0) +
        '장이 지워지고, 예산이 기본값으로 돌아갑니다. 되돌릴 수 없습니다. (지난 내역은 그대로 남습니다)</div>' +
      '<div class="sheet-btns">' +
        '<button class="solid-btn" data-act="doReset" style="background:linear-gradient(135deg,#F04438,#D92D20)">비우기</button>' +
        '<button class="ghost-btn" data-act="closeSheet">취소</button>' +
      '</div>');
  }

  // ------------------------------------------------------------ 클릭 처리

  document.addEventListener('click', function (ev) {
    var overlay = ev.target.classList && ev.target.classList.contains('overlay') ? ev.target : null;
    if (overlay) { closeSheet(); return; }

    var el = ev.target.closest ? ev.target.closest('[data-act]') : null;
    if (!el) return;
    var act = el.getAttribute('data-act');

    switch (act) {
      case 'tabWeek': view = 'week'; render(); window.scrollTo(0, 0); break;
      case 'tabHistory': view = 'history'; render(); window.scrollTo(0, 0); break;
      case 'prev': view = 'week'; applyState(call('shiftWeek', [-1])); break;
      case 'next': view = 'week'; applyState(call('shiftWeek', [1])); break;
      case 'today': view = 'week'; applyState(call('goToday', [])); break;
      case 'openWeek': {
        var key = el.getAttribute('data-key');
        var st = call('selectWeek', [key]);
        view = 'week';
        if (st) applyState(st);
        window.scrollTo(0, 0);
        break;
      }
      case 'budget': budgetSheet(); break;
      case 'reset': confirmReset(); break;
      case 'saveWeek': {
        var saved = call('saveWeek', []);
        if (saved) { applyState(saved); toast('이번 주를 보관했습니다 · 지난 내역에서 볼 수 있습니다'); }
        break;
      }
      case 'reopen': {
        var reopened = call('reopenWeek', []);
        if (reopened) { applyState(reopened); toast('보관을 풀었습니다'); }
        break;
      }
      case 'newWeek': confirmNewWeek(); break;
      case 'doNewWeek': {
        var next = call('startNewWeek', []);
        if (next) { applyState(next); closeSheet(); toast('새 주를 시작했습니다'); window.scrollTo(0, 0); }
        break;
      }
      case 'doReset':
        var afterReset = call('resetWeek', []);
        if (afterReset) { applyState(afterReset); closeSheet(); toast('이번 주 내용을 비웠습니다'); }
        break;
      case 'add': entrySheet(null, el.getAttribute('data-date')); break;
      case 'edit': entrySheet(findEntry(el.getAttribute('data-id')), null); break;
      case 'saveEntry': saveEntry(el); break;
      case 'askDelete': askDelete(el.getAttribute('data-id')); break;
      case 'doDelete':
        var afterDelete = call('deleteEntry', [el.getAttribute('data-id')]);
        if (afterDelete) { applyState(afterDelete); closeSheet(); toast('삭제했습니다'); }
        break;
      case 'addReceipt': receiptSourceSheet(el.getAttribute('data-id')); break;
      case 'scanReceipt': scanReceipt(el.getAttribute('data-id')); break;
      case 'pickReceipt': pickReceipt(el.getAttribute('data-id')); break;
      case 'viewReceipt': viewReceipt(el); break;
      case 'askDeleteReceipt':
        askDeleteReceipt(el.getAttribute('data-id'), el.getAttribute('data-file'));
        break;
      case 'doDeleteReceipt':
        var afterReceiptDelete = call('removeReceipt', [el.getAttribute('data-id'), el.getAttribute('data-file')]);
        if (afterReceiptDelete) { applyState(afterReceiptDelete); closeSheet(); toast('영수증을 지웠습니다'); }
        break;
      case 'openReceiptPdf':
        if (MODE !== 'bridge') { toast('앱에서만 PDF 를 열 수 있습니다'); break; }
        try { callBridge('openReceiptPdf', [el.getAttribute('data-file')]); } catch (e) { toast('PDF 를 열지 못했습니다'); }
        break;
      case 'exportZip': exportZip(el.getAttribute('data-key')); break;
      case 'exportPdf': exportPdfSheet(el.getAttribute('data-key')); break;
      case 'pickPdfMode':
        pdfInclude = el.getAttribute('data-include') === '1';
        syncPdfOptions();
        break;
      case 'makePdf': makePdf(el); break;
      case 'saveExport':
        try {
          callBridge('saveExport', [el.getAttribute('data-name'), el.getAttribute('data-kind')]);
          closeSheet();
        } catch (e) { toast('저장할 곳을 열지 못했습니다'); }
        break;
      case 'shareExport':
        try {
          callBridge('shareExport', [el.getAttribute('data-name'), el.getAttribute('data-kind')]);
          closeSheet();
        } catch (e) { toast('공유할 앱을 열지 못했습니다'); }
        break;
      case 'paste':
        if (window.CardBridge && window.CardBridge.requestClipboard) {
          try {
            window.CardBridge.requestClipboard();
            toast('클립보드에서 가져오는 중…');
          } catch (e) {
            toast('입력창을 길게 눌러 붙여넣어 주세요');
          }
        } else {
          toast('입력창을 길게 눌러 붙여넣어 주세요');
        }
        break;
      case 'clearSms':
        var area = document.getElementById('smsText');
        if (area) { area.value = ''; area.focus(); }
        break;
      case 'analyze': analyzeSms(); break;
      case 'register': registerParsed(el); break;
      case 'backToSms': smsSheet(window.__lastSms || ''); break;
      case 'pickBudget':
        var b = document.getElementById('fBudget');
        if (b) b.value = num(el.getAttribute('data-v'));
        break;
      case 'saveBudget': saveBudget(); break;
      case 'closeSheet': closeSheet(); break;
    }
  });

  // 사진이 file:// 주소를 못 읽는 기기에서는 다리에서 data URL 로 받아 다시 그린다
  document.addEventListener('error', function (ev) {
    var img = ev.target;
    if (!img || img.tagName !== 'IMG' || img.dataset.fb) return;
    var file = img.getAttribute('data-file');
    if (!file || MODE !== 'bridge') return;
    img.dataset.fb = '1';
    try {
      var data = callBridge('imageData', [file, img.getAttribute('data-thumb') === '1']);
      if (data) img.src = data;
    } catch (e) { /* 그대로 둔다 */ }
  }, true);

  // ------------------------------------------------------------ 안드로이드에서 부르는 창구

  window.CorpCardApp = {
    onSharedText: function (text) {
      view = 'week';
      smsSheet(text || '');
      if (text && text.trim()) analyzeSms();
    },
    onClipboard: function (text) {
      var area = document.getElementById('smsText');
      if (area) {
        area.value = text || '';
        toast(text ? '붙여넣었습니다' : '클립보드가 비어 있습니다');
      } else if (text) {
        smsSheet(text);
        analyzeSms();
      }
    },
    onState: function (next) {
      if (!next) return;
      view = 'week';
      applyState(next);
    },
    onPickerMessage: function (message) {
      if (message) toast(message);
    },
    handleBack: function () {
      if (sheetRoot.firstChild) { closeSheet(); return true; }
      if (view !== 'week') { view = 'week'; render(); return true; }
      return false;
    }
  };

  // ------------------------------------------------------------ 시작

  var booted = false;
  function boot() {
    if (booted) return;
    booted = true;

    // 1) 안드로이드 다리
    try {
      var view2 = callBridge('appReady', []);
      if (view2 && view2.week) { MODE = 'bridge'; applyState(view2); return; }
    } catch (e) {
      bridgeError = String((e && e.message) || e);
      console.error('appReady 실패 — 기기 저장 모드로 시작합니다', e);
    }

    // 2) 미리보기용 상태
    if (window.__PREVIEW_STATE__) { MODE = 'preview'; applyState(window.__PREVIEW_STATE__); return; }

    // 3) 이 파일 안의 저장소 (다리가 없어도 화면이 멈추지 않는다)
    MODE = 'local';
    var local = localCall('appReady', []);
    if (local && local.week) { applyState(local); return; }

    // 4) 그마저 안 되면 안내 카드 (무한 '불러오는 중…' 은 없다)
    appEl.innerHTML = '<section class="card summary">' +
      '<div class="remain-label">화면을 열지 못했습니다</div>' +
      '<div class="remain-note">앱을 다시 실행해 주세요. 계속되면 앱을 지우고 다시 설치해 주세요.</div>' +
      '</section>';
  }

  window.addEventListener('load', boot);
  if (document.readyState === 'complete') boot();
  else document.addEventListener('DOMContentLoaded', boot);

  document.getElementById('openSms').addEventListener('click', function () { smsSheet(''); });
  var openEntry = document.getElementById('openEntry');
  if (openEntry) openEntry.addEventListener('click', function () { manualSheet(); });
})();
