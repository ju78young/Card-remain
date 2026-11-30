/* 법카잔여계산기 — 화면 그리기와 버튼 처리.
   계산·저장은 안드로이드(Kotlin)가 하고, 이 파일은 받은 JSON 을 그리기만 한다. */
(function () {
  'use strict';

  var appEl = document.getElementById('app');
  var sheetRoot = document.getElementById('sheetRoot');
  var toastEl = document.getElementById('toast');
  var state = null;
  var toastTimer = null;

  // ------------------------------------------------------------ 다리

  function call(name, args) {
    try {
      if (window.CardBridge && typeof window.CardBridge[name] === 'function') {
        var raw = window.CardBridge[name].apply(null, args || []);
        return raw ? JSON.parse(raw) : null;
      }
      if (window.PreviewBridge) return window.PreviewBridge.call(name, args || []);
    } catch (e) {
      console.error('bridge ' + name, e);
    }
    return null;
  }

  function applyState(next) {
    if (!next || !next.week) return;
    state = next;
    render();
  }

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
    toastTimer = setTimeout(function () { toastEl.hidden = true; }, 1900);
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
      note = '지난 주에 쓴 내역입니다';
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
      var relText = w.relation === 'past' ? '지난 주 기록' : (w.relation === 'future' ? '다음 주 예정' : '남은 평일 ' + w.daysLeft + '일');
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
          '</div>' +
          '<button class="nav-btn" data-act="next" aria-label="다음 주">›</button>' +
        '</div>' +

        '<div class="remain-block">' +
          '<div class="remain-label">' + (over ? '초과 사용' : '남은 잔액') + '</div>' +
          '<div class="remain-amount ' + (over ? 'over' : '') + '">' + won(w.remain) + '</div>' +
          '<div class="remain-note">' + esc(note) + '</div>' +
        '</div>' +

        '<div class="bar"><div class="bar-fill ' + (over ? 'over' : '') + '" style="width:' + pct + '%"></div></div>' +
        '<div class="bar-meta"><span>' + (w.percent || 0) + '% 사용</span><span></span></div>' +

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
          '<button class="ghost-btn danger" data-act="reset">이번 주 초기화</button>' +
        '</div>' +
      '</section>';
  }

  // ------------------------------------------------------------ 요일 카드

  function entryHtml(e) {
    var meta = [];
    if (e.time) meta.push(e.time);
    if (e.weekend) meta.push(e.mmdd + '(' + e.weekday + ') 결제');
    return '' +
      '<button class="entry" data-act="edit" data-id="' + esc(e.id) + '">' +
        '<span class="entry-main">' +
          '<span class="entry-place">' + (e.place ? esc(e.place) : '사용처 미입력') + '</span>' +
          '<span class="entry-meta">' + esc(meta.join(' · ')) + '</span>' +
        '</span>' +
        '<span class="entry-amount">' + won(e.amount) + '</span>' +
      '</button>';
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
      (w.days || []).map(dayHtml).join('');
  }

  function render() {
    if (!state) return;
    var y = window.scrollY;
    appEl.innerHTML = summaryHtml() + daysHtml();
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
      '<textarea id="smsText" class="sms-area" placeholder="[Web발신]\nMY COMPANY 9819 승인\n홍*동님\n11/30 08:32\n20,000원 일시불\n뚱이한우국밥">' + esc(text || '') + '</textarea>' +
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
    var header;
    if (r.cancelled) {
      header = '<div class="warn">취소 문자입니다. 등록하지 않습니다.</div>';
    } else if (!r.ok && r.amount > 0) {
      header = '';
    } else {
      header = '';
    }

    var warn = r.warning ?
      '<div class="warn' + (r.cancelled ? ' bad' : '') + '">' + esc(r.warning) + '</div>' : '';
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
      header + warn + weekendWarn +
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
    var view = call('addEntry', [date, place, amount, btn.getAttribute('data-time') || '']);
    if (view) {
      applyState(view);
      closeSheet();
      toast('등록 완료 · 남은 잔액 ' + won(view.week.remain));
    } else {
      toast('등록하지 못했습니다');
    }
  }

  // ------------------------------------------------------------ 내역 추가·수정

  function entrySheet(entry, dateKey) {
    var editing = !!entry;
    var w = state.week;
    var date = editing ? entry.date : (dateKey || w.days[0].date);
    var amount = editing ? entry.amount : 0;
    var minDate = w.monday;
    var maxDate = w.friday;
    if (editing) { minDate = ''; maxDate = ''; }

    openSheet('' +
      '<div class="sheet-grip"></div>' +
      '<div class="sheet-title">' + (editing ? '내역 수정' : '내역 추가') + '</div>' +
      '<div class="sheet-desc">' + (editing ? '금액이나 사용처를 고쳐 저장하세요.' : '이번 주 ' + esc(w.range) + ' 안에서 고를 수 있습니다.') + '</div>' +
      '<div class="field"><div class="field-label">사용처</div>' +
        '<input id="fPlace" class="input" value="' + esc(editing ? entry.place : '') + '" placeholder="예: 뚱이한우국밥"></div>' +
      '<div class="field-2">' +
        '<div class="field"><div class="field-label">금액(원)</div>' +
          '<input id="fAmount" class="input amount-input" inputmode="numeric" value="' + (amount ? num(amount) : '') + '" placeholder="0"></div>' +
        '<div class="field"><div class="field-label">날짜</div>' +
          '<input id="fDate" class="input" type="date" value="' + esc(date) + '"' +
          (minDate ? ' min="' + minDate + '" max="' + maxDate + '"' : '') + '></div>' +
      '</div>' +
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
    var view = id
      ? call('updateEntry', [id, date, place, amount, time])
      : call('addEntry', [date, place, amount, time]);
    if (view) {
      applyState(view);
      closeSheet();
      toast(id ? '수정했습니다' : '추가했습니다 · 남은 잔액 ' + won(view.week.remain));
    } else {
      toast('저장하지 못했습니다');
    }
  }

  function askDelete(id, onConfirm) {
    openSheet('' +
      '<div class="sheet-grip"></div>' +
      '<div class="sheet-title">내역을 지울까요?</div>' +
      '<div class="sheet-desc">지운 내역은 되돌릴 수 없습니다.</div>' +
      '<div class="sheet-btns">' +
        '<button class="solid-btn" data-act="doDelete" data-id="' + esc(id) + '" style="background:linear-gradient(135deg,#F04438,#D92D20)">삭제</button>' +
        '<button class="ghost-btn" data-act="closeSheet">취소</button>' +
      '</div>');
  }

  // ------------------------------------------------------------ 예산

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
    var view = call('setBudget', [amount]);
    if (view) {
      applyState(view);
      closeSheet();
      toast('주간 예산을 ' + won(amount) + '으로 바꿨습니다');
    } else {
      toast('저장하지 못했습니다');
    }
  }

  function confirmReset() {
    var w = state.week;
    var count = (w.days || []).reduce(function (n, d) { return n + (d.entries || []).length; }, 0);
    openSheet('' +
      '<div class="sheet-grip"></div>' +
      '<div class="sheet-title">' + esc(w.range) + ' 주를 초기화할까요?</div>' +
      '<div class="sheet-desc">내역 ' + count + '건과 바꾼 예산이 지워지고 기본 예산 120,000원으로 돌아갑니다. 되돌릴 수 없습니다.</div>' +
      '<div class="sheet-btns">' +
        '<button class="solid-btn" data-act="doReset" style="background:linear-gradient(135deg,#F04438,#D92D20)">초기화</button>' +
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
      case 'prev': applyState(call('shiftWeek', [-1])); break;
      case 'next': applyState(call('shiftWeek', [1])); break;
      case 'today': applyState(call('goToday', [])); break;
      case 'budget': budgetSheet(); break;
      case 'reset': confirmReset(); break;
      case 'doReset':
        var afterReset = call('resetWeek', []);
        if (afterReset) { applyState(afterReset); closeSheet(); toast('초기화했습니다'); }
        break;
      case 'add': entrySheet(null, el.getAttribute('data-date')); break;
      case 'edit': entrySheet(findEntry(el.getAttribute('data-id')), null); break;
      case 'saveEntry': saveEntry(el); break;
      case 'askDelete': askDelete(el.getAttribute('data-id')); break;
      case 'doDelete':
        var afterDelete = call('deleteEntry', [el.getAttribute('data-id')]);
        if (afterDelete) { applyState(afterDelete); closeSheet(); toast('삭제했습니다'); }
        break;
      case 'paste':
        if (window.CardBridge && window.CardBridge.requestClipboard) {
          window.CardBridge.requestClipboard();
          toast('클립보드에서 가져오는 중…');
        } else {
          toast('이 화면에서는 붙여넣기를 쓸 수 없습니다');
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

  // ------------------------------------------------------------ 안드로이드에서 부르는 창구

  window.CorpCardApp = {
    onSharedText: function (text) {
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
    handleBack: function () {
      if (sheetRoot.firstChild) { closeSheet(); return true; }
      return false;
    }
  };

  // ------------------------------------------------------------ 시작

  var booted = false;
  function boot() {
    if (booted) return;
    booted = true;
    var view = call('appReady', []);
    if (view) { applyState(view); return; }
    if (window.__PREVIEW_STATE__) { applyState(window.__PREVIEW_STATE__); return; }
    appEl.innerHTML = '<section class="card summary"><div class="remain-label">불러오는 중…</div></section>';
  }

  window.addEventListener('load', boot);
  if (document.readyState === 'complete') boot();
  else document.addEventListener('DOMContentLoaded', boot);

  document.getElementById('openSms').addEventListener('click', function () { smsSheet(''); });
})();
