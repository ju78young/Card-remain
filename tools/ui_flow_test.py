#!/usr/bin/env python3
"""화면(assets/www)의 버튼 흐름을 실제 클릭으로 검사한다.

세 가지 환경에서 같은 화면을 돌린다.

  1) 안드로이드 다리 정상    — Kotlin 이 돌려주는 JSON 을 그대로 넣은 스텁
  2) 안드로이드 수신자 규칙  — 실기기와 같이 '다리 자신'을 수신자로 받아야만 실행되는 스텁
  3) 다리 없음(local 폴백)   — 다리가 없어도 화면이 멈추지 않고 JS 저장소·JS 파서로 동작

    python3 tools/ui_flow_test.py
"""
import copy
import json
import pathlib
import sys

from playwright.sync_api import sync_playwright

ROOT = pathlib.Path(__file__).resolve().parents[1]
INDEX = ROOT / "app" / "src" / "main" / "assets" / "www" / "index.html"

SMS_WITH_ALERT = (
    "알림\n[Web발신]\nMY COMPANY 1234 승인\n홍*동님\n11/30 08:32\n20,000원 일시불\n뚱이한우국밥"
)

ZIP_RESULT = {
    "ok": True,
    "name": "법카영수증_20261130-20261204.zip",
    "count": 3,
    "size": 12345,
    "sizeLabel": "12KB",
}
PDF_RESULT = {
    "ok": True,
    "name": "법카사용내역_20261130-20261204.pdf",
    "pages": 2,
    "entries": 3,
    "receipts": 3,
    "includeReceipts": True,
    "size": 120000,
    "sizeLabel": "117KB",
}

STUB = """
window.__calls = [];
const S = JSON.stringify(__STATE__);
const S2 = JSON.stringify(__STATE2__);
const P = JSON.stringify(__PARSED__);
const ZIP = JSON.stringify(__ZIP__);
const PDF = JSON.stringify(__PDF__);
window.CardBridge = {
  appReady: () => { window.__calls.push(['appReady']); return S; },
  getState: () => S,
  selectWeek: (k) => { window.__calls.push(['selectWeek', k]); return S; },
  shiftWeek: (n) => { window.__calls.push(['shiftWeek', n]); return S; },
  goToday: () => { window.__calls.push(['goToday']); return S; },
  setBudget: (a) => { window.__calls.push(['setBudget', a]); return S; },
  resetWeek: () => { window.__calls.push(['resetWeek']); return S; },
  saveWeek: () => { window.__calls.push(['saveWeek']); return S; },
  startNewWeek: () => { window.__calls.push(['startNewWeek']); return S2; },
  reopenWeek: () => { window.__calls.push(['reopenWeek']); return S; },
  addEntry: (d,p,a,t) => { window.__calls.push(['addEntry', d,p,a,t]); return S; },
  updateEntry: (id,d,p,a,t) => { window.__calls.push(['updateEntry', id,d,p,a,t]); return S; },
  deleteEntry: (id) => { window.__calls.push(['deleteEntry', id]); return S; },
  captureReceipt: (id) => { window.__calls.push(['captureReceipt', id]); },
  pickReceipts: (id) => { window.__calls.push(['pickReceipts', id]); },
  removeReceipt: (id, f) => { window.__calls.push(['removeReceipt', id, f]); return S; },
  openReceiptPdf: (f) => { window.__calls.push(['openReceiptPdf', f]); },
  createReceiptZip: (k) => { window.__calls.push(['createReceiptZip', k]); return ZIP; },
  createWeekPdf: (k, inc) => { window.__calls.push(['createWeekPdf', k, inc]); return PDF; },
  saveExport: (n, k) => { window.__calls.push(['saveExport', n, k]); },
  shareExport: (n, k) => { window.__calls.push(['shareExport', n, k]); },
  imageData: (n, t) => '',
  parseSms: (t) => { window.__calls.push(['parseSms', String(t).length]); return P; },
  addParsedSms: (t) => { window.__calls.push(['addParsedSms']); return S; },
  setDefaultBudget: (a) => { window.__calls.push(['setDefaultBudget', a]); return S; },
  requestClipboard: () => { window.__calls.push(['requestClipboard']);
    window.CorpCardApp.onClipboard('11/30 08:32 20,000원 승인 뚱이한우국밥'); }
};
"""

# 실기기(안드로이드 WebView)와 같은 규칙: 수신자가 다리 자신일 때만 실행된다.
ANDROID_STUB = """
window.__calls = [];
const S = JSON.stringify(__STATE__);
const P = JSON.stringify(__PARSED__);
const ZIP = JSON.stringify(__ZIP__);
const PDF = JSON.stringify(__PDF__);
function guard(name, fn) {
  return function () {
    if (this !== window.CardBridge) {
      throw new Error("Error invoking " + name + ": Java bridge method can't be invoked on a non-injected object");
    }
    window.__calls.push([name].concat([].slice.call(arguments)));
    return fn.apply(this, arguments);
  };
}
window.CardBridge = {
  appReady: guard('appReady', () => S),
  getState: guard('getState', () => S),
  shiftWeek: guard('shiftWeek', () => S),
  goToday: guard('goToday', () => S),
  setBudget: guard('setBudget', () => S),
  resetWeek: guard('resetWeek', () => S),
  captureReceipt: guard('captureReceipt', () => {}),
  createReceiptZip: guard('createReceiptZip', () => ZIP),
  createWeekPdf: guard('createWeekPdf', () => PDF),
  parseSms: guard('parseSms', () => P),
  requestClipboard: guard('requestClipboard', () => {})
};
"""


PARSE_JS = """(text) => {
  const r = window.__corpcardLocal.debugParseSms(text);
  const d = r.date;
  const pad = (n) => (n < 10 ? '0' : '') + n;
  return Object.assign({}, r, {
    date: d ? d.getFullYear() + '-' + pad(d.getMonth() + 1) + '-' + pad(d.getDate()) : null
  });
}
"""


def make_stub(template, state, state2, parsed):
    return (template.replace("__STATE2__", json.dumps(state2, ensure_ascii=False))
                    .replace("__STATE__", json.dumps(state, ensure_ascii=False))
                    .replace("__ZIP__", json.dumps(ZIP_RESULT, ensure_ascii=False))
                    .replace("__PDF__", json.dumps(PDF_RESULT, ensure_ascii=False))
                    .replace("__PARSED__", json.dumps(parsed, ensure_ascii=False)))


def main():
    states = json.loads((ROOT / "preview_states.json").read_text(encoding="utf-8"))
    state = states["main"]
    state2 = copy.deepcopy(state)
    state2["week"]["key"] = "2026-12-07"
    state2["week"]["monday"] = "2026-12-07"
    state2["week"]["friday"] = "2026-12-11"
    state2["week"]["range"] = "12.7(월) ~ 11(금)"
    state2["week"]["badge"] = "다음 주"
    state2["selected"] = "2026-12-07"
    parsed = json.loads((ROOT / "preview_parsed.json").read_text(encoding="utf-8"))
    history_state = states["history"]
    entry_id = state["week"]["days"][0]["entries"][0]["id"]
    history = history_state.get("history") or []

    results = []

    def check(name, condition, detail=""):
        results.append((name, bool(condition), detail))

    with sync_playwright() as p:
        browser = p.chromium.launch()
        for phase, fn in (
            ("다리 정상", run_bridge_mode),
            ("안드로이드 수신자 규칙", run_android_mode),
            ("다리 없음(local 폴백)", run_local_mode),
        ):
            try:
                fn(browser, check, state, state2, history_state, parsed, entry_id, history, phase)
            except Exception as e:  # 화면이 멈춘 지점을 알려 준다
                check(f"[{phase}] 흐름 중단 없음", False, str(e).splitlines()[0])
        browser.close()

    ok = all(r[1] for r in results)
    for name, passed, detail in results:
        print(("[ OK ] " if passed else "[FAIL] ") + name + (f"  → {detail}" if not passed and detail else ""))
    print(("모두 통과" if ok else "실패 있음") + f" ({sum(1 for r in results if r[1])}/{len(results)})")
    return 0 if ok else 1


def open_page(browser, phase, init_script=None):
    page = browser.new_page(viewport={"width": 412, "height": 915})
    errors = []
    page.on("pageerror", lambda e: errors.append(str(e)))
    if init_script:
        page.add_init_script(init_script)
    page.goto(INDEX.as_uri())
    return page, errors


def run_bridge_mode(browser, check, state, state2, history_state, parsed, entry_id, history, phase):
    tag = f"[{phase}] "
    page, errors = open_page(browser, phase, make_stub(STUB, state, state2, parsed))
    page.wait_for_selector(".remain-amount")

    def calls():
        return page.evaluate("window.__calls")

    # 1) 첫 화면 — 요약·제출 버튼
    check(tag + "첫 화면 잔액 58,500원", page.inner_text(".remain-amount").strip() == "58,500원",
          page.inner_text(".remain-amount"))
    check(tag + "경리 제출 카드에 두 버튼", page.locator(".exp-btn").count() == 2)
    check(tag + "영수증 ZIP 버튼 문구", "영수증만 ZIP 내보내기" in page.inner_text(".exp-btn.zip"))
    check(tag + "사용내역 PDF 버튼 문구", "사용내역 PDF 저장" in page.inner_text(".exp-btn.pdf"))
    check(tag + "내역마다 영수증 줄이 붙음",
          page.locator(".entry-block").count() >= 3 and page.locator(".receipt-add").count() >= 3)

    # 2) 영수증 넣기 — 스캔 / 파일
    page.click(".receipt-add")
    page.wait_for_timeout(120)
    check(tag + "영수증 넣기 시트 열림", "영수증 넣기" in page.inner_text(".sheet-title"))
    page.click("[data-act='scanReceipt']")
    page.wait_for_timeout(120)
    check(tag + "스캔 → captureReceipt(내역 id)",
          any(c[0] == "captureReceipt" and c[1] == entry_id for c in calls()), calls()[-3:])
    page.click(".receipt-add")
    page.click("[data-act='pickReceipt']")
    page.wait_for_timeout(120)
    check(tag + "파일 선택 → pickReceipts(내역 id)",
          any(c[0] == "pickReceipts" and c[1] == entry_id for c in calls()), calls()[-3:])

    # 3) 영수증 크게 보기 → 삭제
    page.click(".rthumb")
    page.wait_for_timeout(120)
    check(tag + "영수증 크게 보기", page.locator(".viewer-img").count() == 1)
    page.click("[data-act='askDeleteReceipt']")
    page.click("[data-act='doDeleteReceipt']")
    page.wait_for_timeout(150)
    dele = [c for c in calls() if c[0] == "removeReceipt"]
    check(tag + "영수증 삭제 → removeReceipt(id, 파일)", dele and dele[-1][1] == entry_id, dele[-1] if dele else None)

    # 4) 다리가 새 상태를 밀어 넣으면 화면이 바뀐다
    page.evaluate("(s) => window.CorpCardApp.onState(s)", state2)
    page.wait_for_timeout(150)
    check(tag + "onState 로 다음 주 화면", "12.7" in page.inner_text(".week-range"), page.inner_text(".week-range"))

    # 5) 영수증만 ZIP
    page.evaluate("(s) => window.CorpCardApp.onState(s)", state)
    page.wait_for_timeout(150)
    page.click(".exp-btn.zip")
    page.wait_for_timeout(150)
    zc = [c for c in calls() if c[0] == "createReceiptZip"]
    check(tag + "ZIP → createReceiptZip(주)", zc and zc[-1][1] == state["week"]["key"], zc[-1] if zc else None)
    check(tag + "ZIP 결과 시트에 장수·이름", "3장" in page.inner_text(".sheet") and "법카영수증_" in page.inner_text(".sheet"))
    page.click("[data-act='saveExport']")
    page.wait_for_timeout(120)
    sv = [c for c in calls() if c[0] == "saveExport"]
    check(tag + "ZIP 폰에 저장 → saveExport(zip)", sv and sv[-1][2] == "zip", sv[-1] if sv else None)

    # 6) 사용내역 PDF — 내역표만 / 영수증 함께
    page.click(".exp-btn.pdf")
    page.wait_for_timeout(150)
    check(tag + "PDF 옵션 기본은 '영수증 함께'", page.locator(".opt.on").count() == 1
          and "영수증 함께" in page.inner_text(".opt.on"))
    page.click("[data-act='pickPdfMode'][data-include='0']")
    page.click("[data-act='makePdf']")
    page.wait_for_timeout(150)
    pc = [c for c in calls() if c[0] == "createWeekPdf"]
    check(tag + "PDF → createWeekPdf(주, false)", pc and pc[-1][1] == state["week"]["key"] and pc[-1][2] is False,
          pc[-1] if pc else None)
    check(tag + "PDF 결과 시트", "2쪽" in page.inner_text(".sheet"))
    page.click("[data-act='shareExport']")
    page.wait_for_timeout(120)
    sh = [c for c in calls() if c[0] == "shareExport"]
    check(tag + "PDF 공유 → shareExport(pdf)", sh and sh[-1][2] == "pdf", sh[-1] if sh else None)

    page.evaluate("window.CorpCardApp.handleBack()")
    page.wait_for_timeout(100)

    # 7) 지난 내역 탭 — 지난 주들이 쌓인 상태로 바꿔 확인한다
    page.evaluate("(s) => window.CorpCardApp.onState(s)", history_state)
    page.wait_for_timeout(150)
    page.click("#tabHistory")
    page.wait_for_timeout(150)
    check(tag + "지난 내역 탭으로 전환", page.locator(".hist").count() == len(history), page.locator(".hist").count())
    check(tag + "지난 내역은 최신 주부터", "11.23" in page.inner_text(".hist"))
    check(tag + "지난 내역 카드에서 바로 내보내기", page.locator(".hist .tail-btn").count() == len(history) * 3)

    hist_key = history[0]["key"] if history else "2026-11-23"
    page.click(f".hist [data-act='exportZip'][data-key='{hist_key}']")
    page.wait_for_timeout(150)
    zc2 = [c for c in calls() if c[0] == "createReceiptZip"]
    check(tag + "지난 주 ZIP → 그 주 key", zc2 and zc2[-1][1] == hist_key, zc2[-1] if zc2 else None)
    page.evaluate("window.CorpCardApp.handleBack()")

    page.click(f".hist-main[data-key='{hist_key}']")
    page.wait_for_timeout(150)
    sel = [c for c in calls() if c[0] == "selectWeek"]
    check(tag + "지난 주 열기 → selectWeek(key)", sel and sel[-1][1] == hist_key, sel[-1] if sel else None)
    check(tag + "열면 이번 주 탭으로 돌아옴", "active" in page.get_attribute("#tabWeek", "class"))

    # 8) 이번 주 보관 · 새 주 시작
    page.click("[data-act='saveWeek']")
    page.wait_for_timeout(120)
    check(tag + "이번 주 보관 → saveWeek", ["saveWeek"] in calls())
    page.click("[data-act='newWeek']")
    page.click("[data-act='doNewWeek']")
    page.wait_for_timeout(150)
    check(tag + "새 주 시작 → startNewWeek", ["startNewWeek"] in calls())
    check(tag + "새 주 화면으로 이동", "12.7" in page.inner_text(".week-range"), page.inner_text(".week-range"))

    # 9) 문자·직접 입력 흐름
    page.click("#openSms")
    page.fill("#smsText", SMS_WITH_ALERT)
    page.click("[data-act='analyze']")
    page.wait_for_timeout(150)
    check(tag + "문자 분석 금액 20,000", page.input_value("#pAmount").replace(",", "") == "20000")
    page.click("[data-act='register']")
    page.wait_for_timeout(150)
    add = [c for c in calls() if c[0] == "addEntry"]
    check(tag + "문자 등록 → addEntry(2026-11-30, 뚱이한우국밥, 20000, 08:32)",
          add and add[-1][1:] == ["2026-11-30", "뚱이한우국밥", 20000, "08:32"], add[-1] if add else None)

    page.click(".entry")
    page.fill("#fAmount", "21000")
    page.click("[data-act='saveEntry']")
    page.wait_for_timeout(150)
    upd = [c for c in calls() if c[0] == "updateEntry"]
    check(tag + "내역 수정 → updateEntry(id, …, 21000)", upd and upd[-1][1] == entry_id and upd[-1][4] == 21000,
          upd[-1] if upd else None)

    page.click(".entry")
    page.click("[data-act='askDelete']")
    page.click("[data-act='doDelete']")
    page.wait_for_timeout(150)
    check(tag + "내역 삭제 → deleteEntry(id)", [c for c in calls() if c[0] == "deleteEntry"])

    check(tag + "자바스크립트 오류 없음", not errors, errors)
    page.close()


def run_android_mode(browser, check, state, state2, history_state, parsed, entry_id, history, phase):
    """실기기 규칙(수신자 확인)에서도 화면이 뜨고 버튼이 다리를 부를 수 있어야 한다."""
    page, errors = open_page(browser, phase, make_stub(ANDROID_STUB, state, state2, parsed))
    page.wait_for_timeout(350)
    tag = f"[{phase}] "

    body = page.inner_text("#app")
    check(tag + "'불러오는 중…' 에 멈추지 않음", "불러오는 중" not in body, body[:40])
    check(tag + "잔액이 그려짐", page.locator(".remain-amount").count() == 1
          and page.inner_text(".remain-amount").strip() == "58,500원", page.inner_text(".remain-amount"))
    check(tag + "안드로이드 다리를 실제로 호출", page.evaluate("window.__calls.length") > 0)

    page.click("#tabHistory")
    page.wait_for_timeout(150)
    check(tag + "지난 내역 탭이 열림",
          "active" in page.get_attribute("#tabHistory", "class") and page.locator(".empty-history").count() == 1)
    page.click("#tabWeek")

    page.click(".exp-btn.zip")
    page.wait_for_timeout(150)
    check(tag + "ZIP 결과가 시트에 보임", "3장" in page.inner_text(".sheet"))
    page.evaluate("window.CorpCardApp.handleBack()")
    page.wait_for_timeout(100)

    page.click("#openSms")
    page.fill("#smsText", SMS_WITH_ALERT)
    page.click("[data-act='analyze']")
    page.wait_for_timeout(200)
    check(tag + "알림 머리말 문자 분석 성공", page.locator("#pAmount").count() == 1)
    check(tag + "분석 금액 20,000원", page.input_value("#pAmount").replace(",", "") == "20000")
    check(tag + "자바스크립트 오류 없음", not errors, errors)
    page.close()


def run_local_mode(browser, check, state, state2, history_state, parsed, entry_id, history, phase):
    """다리가 아예 없어도 JS 저장소·JS 파서로 앱이 동작해야 한다."""
    page, errors = open_page(browser, phase)
    page.wait_for_selector(".remain-amount")
    tag = f"[{phase}] "

    check(tag + "기본 예산으로 화면이 뜸", page.inner_text(".remain-amount").strip() == "120,000원",
          page.inner_text(".remain-amount"))
    check(tag + "기기 저장 모드 안내가 보임", page.locator(".mode-note").count() == 1)
    check(tag + "제출 버튼은 그대로 보임", page.locator(".exp-btn").count() == 2)

    page.evaluate("""() => { try { localStorage.clear(); } catch (e) {} }""")

    parsed_js = page.evaluate(PARSE_JS, SMS_WITH_ALERT)
    check(tag + "JS 파서: 금액 20,000", parsed_js["amount"] == 20000, parsed_js)
    check(tag + "JS 파서: 사용처 뚱이한우국밥", parsed_js["place"] == "뚱이한우국밥", parsed_js)
    check(tag + "JS 파서: 날짜 2026-11-30", str(parsed_js.get("date") or "").startswith("2026-11-30"), parsed_js)

    # 내역 등록 → 주를 넘겨도 지난 내역에 남는지(초기화 없이 저장)
    page.click("#openSms")
    page.fill("#smsText", SMS_WITH_ALERT)
    page.click("[data-act='analyze']")
    page.wait_for_timeout(150)
    page.click("[data-act='register']")
    page.wait_for_timeout(200)
    check(tag + "등록 후 잔액 100,000원", page.inner_text(".remain-amount").strip() == "100,000원",
          page.inner_text(".remain-amount"))
    page.click("[data-act='newWeek']")
    page.click("[data-act='doNewWeek']")
    page.wait_for_timeout(200)
    check(tag + "새 주 시작 후 잔액 120,000원", page.inner_text(".remain-amount").strip() == "120,000원",
          page.inner_text(".remain-amount"))
    page.click("#tabHistory")
    page.wait_for_timeout(150)
    check(tag + "초기화 없이 지난 내역에 남음", page.locator(".hist").count() == 1,
          page.locator(".hist").count())
    check(tag + "지난 내역에 20,000원 기록", "20,000원" in page.inner_text(".hist"))

    page.click("#tabWeek")
    page.click(".exp-btn.zip")
    page.wait_for_timeout(150)
    check(tag + "기기 저장 모드에서는 내보내기 안내", "앱에서만" in page.inner_text("#toast"),
          page.inner_text("#toast"))

    page.reload()
    page.wait_for_selector(".remain-amount")
    page.click("#tabHistory")
    page.wait_for_timeout(150)
    check(tag + "새로고침 후에도 지난 내역 유지", page.locator(".hist").count() == 1)

    check(tag + "자바스크립트 오류 없음", not errors, errors)
    page.close()


if __name__ == "__main__":
    sys.exit(main())
