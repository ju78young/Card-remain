#!/usr/bin/env python3
"""화면(assets/www)의 버튼 흐름을 실제 클릭으로 검사한다.

세 가지 환경에서 같은 화면을 돌린다.

  1) 안드로이드 다리 정상    — Kotlin 이 돌려주는 JSON 을 그대로 넣은 스텁
  2) 안드로이드 수신자 규칙  — 실기기와 같이 '다리 자신'을 수신자로 받아야만 실행되는 스텁
                              (v1.0.0 실기기 버그 재현 → v1.0.1 수정 확인)
  3) 다리 없음(local 폴백)   — 다리가 아예 없어도 화면이 멈추지 않고 JS 저장소·JS 파서로 동작

    python3 tools/ui_flow_test.py
"""
import json
import pathlib
import sys

from playwright.sync_api import sync_playwright

ROOT = pathlib.Path(__file__).resolve().parents[1]
INDEX = ROOT / "app" / "src" / "main" / "assets" / "www" / "index.html"

SMS_WITH_ALERT = (
    "알림\n[Web발신]\nMY COMPANY 1234 승인\n홍*동님\n11/30 08:32\n20,000원 일시불\n뚱이한우국밥"
)

STUB = """
window.__calls = [];
const S = JSON.stringify(__STATE__);
const P = JSON.stringify(__PARSED__);
window.CardBridge = {
  appReady: () => { window.__calls.push(['appReady']); return S; },
  getState: () => S,
  selectWeek: (k) => { window.__calls.push(['selectWeek', k]); return S; },
  shiftWeek: (n) => { window.__calls.push(['shiftWeek', n]); return S; },
  goToday: () => { window.__calls.push(['goToday']); return S; },
  setBudget: (a) => { window.__calls.push(['setBudget', a]); return S; },
  resetWeek: () => { window.__calls.push(['resetWeek']); return S; },
  addEntry: (d,p,a,t) => { window.__calls.push(['addEntry', d,p,a,t]); return S; },
  updateEntry: (id,d,p,a,t) => { window.__calls.push(['updateEntry', id,d,p,a,t]); return S; },
  deleteEntry: (id) => { window.__calls.push(['deleteEntry', id]); return S; },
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
  addEntry: guard('addEntry', () => S),
  updateEntry: guard('updateEntry', () => S),
  deleteEntry: guard('deleteEntry', () => S),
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
}"""


def make_stub(template, state, parsed):
    return (template.replace("__STATE__", json.dumps(state, ensure_ascii=False))
                    .replace("__PARSED__", json.dumps(parsed, ensure_ascii=False)))


def main():
    state = json.loads((ROOT / "preview_states.json").read_text(encoding="utf-8"))["main"]
    parsed = json.loads((ROOT / "preview_parsed.json").read_text(encoding="utf-8"))
    entry_id = state["week"]["days"][0]["entries"][0]["id"]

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
                fn(browser, check, state, parsed, entry_id, phase)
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


def run_bridge_mode(browser, check, state, parsed, entry_id, phase):
    page, errors = open_page(browser, phase, make_stub(STUB, state, parsed))
    page.wait_for_selector(".remain-amount")

    def calls():
        return page.evaluate("window.__calls")

    tag = f"[{phase}] "
    check(tag + "첫 화면 잔액 100,000원", page.inner_text(".remain-amount").strip() == "100,000원",
          page.inner_text(".remain-amount"))

    # 1) 내역 추가 (화요일 + 버튼)
    page.click(".add-mini")
    page.fill("#fPlace", "테스트가맹점")
    page.fill("#fAmount", "5000")
    page.fill("#fDate", "2026-12-01")
    page.click("[data-act='saveEntry']")
    page.wait_for_timeout(150)
    add = [c for c in calls() if c[0] == "addEntry"]
    check(tag + "내역 추가 → addEntry(날짜, 사용처, 금액)",
          add and add[-1][1:] == ["2026-12-01", "테스트가맹점", 5000, ""], add[-1] if add else None)
    check(tag + "저장 후 시트 닫힘", page.locator(".sheet").count() == 0)

    # 2) 내역 수정
    page.click(".entry")
    page.fill("#fAmount", "21000")
    page.click("[data-act='saveEntry']")
    page.wait_for_timeout(150)
    upd = [c for c in calls() if c[0] == "updateEntry"]
    check(tag + "내역 수정 → updateEntry(id, 날짜, 사용처, 21000)",
          upd and upd[-1][1] == entry_id and upd[-1][4] == 21000, upd[-1] if upd else None)

    # 3) 내역 삭제
    page.click(".entry")
    page.click("[data-act='askDelete']")
    page.click("[data-act='doDelete']")
    page.wait_for_timeout(150)
    dele = [c for c in calls() if c[0] == "deleteEntry"]
    check(tag + "내역 삭제 → deleteEntry(id)", dele and dele[-1][1] == entry_id, dele[-1] if dele else None)

    # 4) 문자 붙여넣기 → 분석 → 등록
    page.click("#openSms")
    page.click("[data-act='paste']")
    page.wait_for_timeout(200)
    check(tag + "붙여넣기 → requestClipboard 호출", ["requestClipboard"] in calls())
    check(tag + "클립보드 내용이 입력창에 들어감",
          "뚱이한우국밥" in page.input_value("#smsText"), page.input_value("#smsText")[:40])
    page.click("[data-act='analyze']")
    page.wait_for_timeout(150)
    check(tag + "분석 결과 금액 20,000", page.input_value("#pAmount").replace(",", "") == "20000")
    check(tag + "분석 결과 사용처 뚱이한우국밥", page.input_value("#pPlace") == "뚱이한우국밥")
    page.click("[data-act='register']")
    page.wait_for_timeout(150)
    add2 = [c for c in calls() if c[0] == "addEntry"]
    check(tag + "문자 등록 → addEntry(2026-11-30, 뚱이한우국밥, 20000, 08:32)",
          add2 and add2[-1][1:] == ["2026-11-30", "뚱이한우국밥", 20000, "08:32"],
          add2[-1] if add2 else None)

    # 5) 공유로 들어온 문자
    page.evaluate("window.CorpCardApp.onSharedText('11/30 12:00 8,000원 승인 테스트식당')")
    page.wait_for_timeout(200)
    check(tag + "공유 문자 → 바로 분석 결과 시트",
          page.locator("#pAmount").count() == 1 and page.locator(".result-card").count() == 1)
    check(tag + "공유 문자 → parseSms 호출", len([c for c in calls() if c[0] == "parseSms"]) >= 2)
    page.evaluate("window.CorpCardApp.handleBack()")
    page.wait_for_timeout(100)
    check(tag + "뒤로가기로 시트 닫힘", page.locator(".sheet").count() == 0)

    # 6) 주 이동
    page.click("[data-act='prev']")
    page.click("[data-act='next']")
    shift = [c for c in calls() if c[0] == "shiftWeek"]
    check(tag + "주 이동 → shiftWeek(-1), shiftWeek(1)",
          shift[-2:] == [["shiftWeek", -1], ["shiftWeek", 1]], shift)

    # 7) 예산 변경
    page.click("[data-act='budget']")
    page.fill("#fBudget", "150000")
    page.click("[data-act='saveBudget']")
    page.wait_for_timeout(150)
    bud = [c for c in calls() if c[0] == "setBudget"]
    check(tag + "예산 변경 → setBudget(150000)", bud and bud[-1][1] == 150000, bud[-1] if bud else None)

    # 8) 초기화
    page.click("[data-act='reset']")
    page.click("[data-act='doReset']")
    page.wait_for_timeout(150)
    check(tag + "초기화 → resetWeek 호출", ["resetWeek"] in calls())

    # 9) 하단 '직접 입력' 버튼
    page.click("#openEntry")
    page.wait_for_timeout(120)
    check(tag + "직접 입력 → 시트 열림", page.inner_text(".sheet-title").strip() == "직접 입력")
    week = state["week"]
    fdate = page.input_value("#fDate")
    check(tag + "직접 입력 날짜 기본값이 이번 주 평일",
          week["monday"] <= fdate <= week["friday"] and page.get_attribute("#fDate", "min") == week["monday"]
          and page.get_attribute("#fDate", "max") == week["friday"], fdate)
    page.fill("#fPlace", "수동입력식당")
    page.fill("#fAmount", "7000")
    page.click("[data-act='saveEntry']")
    page.wait_for_timeout(150)
    add3 = [c for c in calls() if c[0] == "addEntry"]
    check(tag + "직접 입력 → addEntry(날짜, 수동입력식당, 7000)",
          add3 and add3[-1][1] == fdate and add3[-1][2] == "수동입력식당" and add3[-1][3] == 7000,
          add3[-1] if add3 else None)

    # 10) 화면 오류 없음
    check(tag + "자바스크립트 오류 없음", not errors, errors)
    page.close()


def run_android_mode(browser, check, state, parsed, entry_id, phase):
    """실기기 규칙(수신자 확인)에서도 화면이 뜨고 문자가 분석되어야 한다."""
    page, errors = open_page(browser, phase, make_stub(ANDROID_STUB, state, parsed))
    page.wait_for_timeout(300)
    tag = f"[{phase}] "

    body = page.inner_text("#app")
    check(tag + "'불러오는 중…' 에 멈추지 않음", "불러오는 중" not in body, body[:40])
    check(tag + "잔액이 그려짐", page.locator(".remain-amount").count() == 1
          and page.inner_text(".remain-amount").strip() == "100,000원")
    check(tag + "안드로이드 다리를 실제로 호출", page.evaluate("window.__calls.length") > 0,
          page.evaluate("window.__calls"))

    page.click("#openSms")
    page.fill("#smsText", SMS_WITH_ALERT)
    page.click("[data-act='analyze']")
    page.wait_for_timeout(200)
    check(tag + "알림 머리말 문자 분석 성공", page.locator("#pAmount").count() == 1)
    check(tag + "분석 금액 20,000원", page.input_value("#pAmount").replace(",", "") == "20000",
          page.input_value("#pAmount") if page.locator("#pAmount").count() else "")
    check(tag + "'분석할 수 없습니다' 토스트 없음",
          page.locator("#toast").inner_text().find("분석할 수 없습니다") < 0
          if page.locator("#toast").count() else True)
    check(tag + "자바스크립트 오류 없음", not errors, errors)
    page.close()


def run_local_mode(browser, check, state, parsed, entry_id, phase):
    """다리가 아예 없어도 JS 저장소·JS 파서로 앱이 동작해야 한다."""
    page, errors = open_page(browser, phase)
    page.wait_for_selector(".remain-amount")
    tag = f"[{phase}] "

    check(tag + "기본 예산으로 화면이 뜸", page.inner_text(".remain-amount").strip() == "120,000원",
          page.inner_text(".remain-amount"))
    check(tag + "기기 저장 모드 안내가 보임", page.locator(".mode-note").count() == 1)

    page.evaluate("""() => { try { localStorage.clear(); } catch (e) {} }""")

    # 알림 머리말 문자가 JS 파서로도 정확히 읽히는지
    parsed_js = page.evaluate(PARSE_JS, SMS_WITH_ALERT)
    check(tag + "JS 파서: 금액 20,000", parsed_js["amount"] == 20000, parsed_js)
    check(tag + "JS 파서: 사용처 뚱이한우국밥", parsed_js["place"] == "뚱이한우국밥", parsed_js)
    check(tag + "JS 파서: 날짜 2026-11-30", str(parsed_js.get("date") or "").startswith("2026-11-30"), parsed_js)
    check(tag + "JS 파서: 시각 08:32", parsed_js["time"] == "08:32", parsed_js)

    for sms, amount, place in (
        ("[Web발신] 카드승인 12/01 12:10 8,500원 일시불 스타벅스 정관점", 8500, "스타벅스 정관점"),
        ("11/30 15:20 150,000원 3개월 할부 이마트 정관점", 150000, "이마트 정관점"),
        ("11/30 08:32 20,000원 승인 뚱이한우국밥\n누적 350,000원", 20000, "뚱이한우국밥"),
    ):
        got = page.evaluate(PARSE_JS, sms)
        check(tag + f"JS 파서: {place} {amount:,}원",
              got["amount"] == amount and got["place"] == place, got)

    # 화면에서 문자 분석 → 등록 → 새로고침 후에도 남는지
    page.click("#openSms")
    page.fill("#smsText", SMS_WITH_ALERT)
    page.click("[data-act='analyze']")
    page.wait_for_timeout(200)
    check(tag + "문자 분석 시트 열림", page.locator("#pAmount").count() == 1)
    page.click("[data-act='register']")
    page.wait_for_timeout(200)
    check(tag + "등록 후 잔액 100,000원", page.inner_text(".remain-amount").strip() == "100,000원",
          page.inner_text(".remain-amount"))
    check(tag + "등록된 사용처가 화면에 보임", "뚱이한우국밥" in page.inner_text("#app"))

    page.reload()
    page.wait_for_selector(".remain-amount")
    check(tag + "새로고침 후에도 기록 유지", page.inner_text(".remain-amount").strip() == "100,000원",
          page.inner_text(".remain-amount"))

    # 하단 '직접 입력'
    page.click("#openEntry")
    page.wait_for_timeout(150)
    page.fill("#fPlace", "수동입력식당")
    page.fill("#fAmount", "7000")
    page.click("[data-act='saveEntry']")
    page.wait_for_timeout(200)
    check(tag + "직접 입력 → 잔액 93,000원", page.inner_text(".remain-amount").strip() == "93,000원",
          page.inner_text(".remain-amount"))
    check(tag + "자바스크립트 오류 없음", not errors, errors)
    page.close()


if __name__ == "__main__":
    sys.exit(main())
