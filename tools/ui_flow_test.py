#!/usr/bin/env python3
"""화면(assets/www)의 버튼 흐름을 실제 클릭으로 검사한다.

안드로이드 다리(CardBridge)만 기록용 스텁으로 바꾸고, 앱과 똑같은 JS 를 돌려서
'내역 추가/수정/삭제, 문자 분석→등록, 예산 변경, 주 이동'이 부르는 함수와 인자를 확인한다.

    python3 tools/ui_flow_test.py
"""
import json
import pathlib
import sys

from playwright.sync_api import sync_playwright

ROOT = pathlib.Path(__file__).resolve().parents[1]
INDEX = ROOT / "app" / "src" / "main" / "assets" / "www" / "index.html"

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


def make_stub(state, parsed):
    return (STUB.replace("__STATE__", json.dumps(state, ensure_ascii=False))
                .replace("__PARSED__", json.dumps(parsed, ensure_ascii=False)))


def main():
    state = json.loads((ROOT / "preview_states.json").read_text(encoding="utf-8"))["main"]
    parsed = json.loads((ROOT / "preview_parsed.json").read_text(encoding="utf-8"))
    entry_id = state["week"]["days"][0]["entries"][0]["id"]

    results = []

    def check(name, condition, detail=""):
        results.append((name, bool(condition), detail))

    try:
        run(results, check, state, parsed, entry_id)
    except Exception as e:  # 화면이 멈춘 지점을 알려 준다
        check("흐름 중단 없음", False, str(e).splitlines()[0])
    ok = all(r[1] for r in results)
    for name, passed, detail in results:
        print(("[ OK ] " if passed else "[FAIL] ") + name + (f"  → {detail}" if not passed and detail else ""))
    print(("모두 통과" if ok else "실패 있음") + f" ({sum(1 for r in results if r[1])}/{len(results)})")
    return 0 if ok else 1


def run(results, check, state, parsed, entry_id):
    with sync_playwright() as p:
        browser = p.chromium.launch()
        page = browser.new_page(viewport={"width": 412, "height": 915})
        errors = []
        page.on("pageerror", lambda e: errors.append(str(e)))
        page.add_init_script(make_stub(state, parsed))
        page.goto(INDEX.as_uri())
        page.wait_for_selector(".remain-amount")

        def calls():
            return page.evaluate("window.__calls")

        check("첫 화면 잔액 100,000원", page.inner_text(".remain-amount").strip() == "100,000원",
              page.inner_text(".remain-amount"))

        # 1) 내역 추가 (화요일 + 버튼)
        page.click(".add-mini")
        page.fill("#fPlace", "테스트가맹점")
        page.fill("#fAmount", "5000")
        page.fill("#fDate", "2026-12-01")
        page.click("[data-act='saveEntry']")
        page.wait_for_timeout(150)
        add = [c for c in calls() if c[0] == "addEntry"]
        check("내역 추가 → addEntry(날짜, 사용처, 금액)",
              add and add[-1][1:] == ["2026-12-01", "테스트가맹점", 5000, ""], add[-1] if add else None)
        check("저장 후 시트 닫힘", page.locator(".sheet").count() == 0)

        # 2) 내역 수정
        page.click(".entry")
        page.fill("#fAmount", "21000")
        page.click("[data-act='saveEntry']")
        page.wait_for_timeout(150)
        upd = [c for c in calls() if c[0] == "updateEntry"]
        check("내역 수정 → updateEntry(id, 날짜, 사용처, 21000)",
              upd and upd[-1][1] == entry_id and upd[-1][4] == 21000, upd[-1] if upd else None)

        # 3) 내역 삭제
        page.click(".entry")
        page.click("[data-act='askDelete']")
        page.click("[data-act='doDelete']")
        page.wait_for_timeout(150)
        dele = [c for c in calls() if c[0] == "deleteEntry"]
        check("내역 삭제 → deleteEntry(id)", dele and dele[-1][1] == entry_id, dele[-1] if dele else None)

        # 4) 문자 붙여넣기 → 분석 → 등록
        page.click("#openSms")
        page.click("[data-act='paste']")
        page.wait_for_timeout(200)
        check("붙여넣기 → requestClipboard 호출", ["requestClipboard"] in calls())
        check("클립보드 내용이 입력창에 들어감",
              "뚱이한우국밥" in page.input_value("#smsText"), page.input_value("#smsText")[:40])
        page.click("[data-act='analyze']")
        page.wait_for_timeout(150)
        check("분석 결과 금액 20,000", page.input_value("#pAmount").replace(",", "") == "20000")
        check("분석 결과 사용처 뚱이한우국밥", page.input_value("#pPlace") == "뚱이한우국밥")
        page.click("[data-act='register']")
        page.wait_for_timeout(150)
        add2 = [c for c in calls() if c[0] == "addEntry"]
        check("문자 등록 → addEntry(2026-11-30, 뚱이한우국밥, 20000, 08:32)",
              add2 and add2[-1][1:] == ["2026-11-30", "뚱이한우국밥", 20000, "08:32"],
              add2[-1] if add2 else None)

        # 5) 공유로 들어온 문자
        page.evaluate("window.CorpCardApp.onSharedText('11/30 12:00 8,000원 승인 테스트식당')")
        page.wait_for_timeout(200)
        check("공유 문자 → 바로 분석 결과 시트", page.locator("#pAmount").count() == 1 and page.locator(".result-card").count() == 1)
        check("공유 문자 → parseSms 호출", len([c for c in calls() if c[0] == "parseSms"]) >= 2)
        page.evaluate("window.CorpCardApp.handleBack()")
        page.wait_for_timeout(100)
        check("뒤로가기로 시트 닫힘", page.locator(".sheet").count() == 0)

        # 6) 주 이동
        page.click("[data-act='prev']")
        page.click("[data-act='next']")
        shift = [c for c in calls() if c[0] == "shiftWeek"]
        check("주 이동 → shiftWeek(-1), shiftWeek(1)", shift[-2:] == [["shiftWeek", -1], ["shiftWeek", 1]], shift)

        # 7) 예산 변경
        page.click("[data-act='budget']")
        page.fill("#fBudget", "150000")
        page.click("[data-act='saveBudget']")
        page.wait_for_timeout(150)
        bud = [c for c in calls() if c[0] == "setBudget"]
        check("예산 변경 → setBudget(150000)", bud and bud[-1][1] == 150000, bud[-1] if bud else None)

        # 8) 초기화
        page.click("[data-act='reset']")
        page.click("[data-act='doReset']")
        page.wait_for_timeout(150)
        check("초기화 → resetWeek 호출", ["resetWeek"] in calls())

        # 9) 화면 오류 없음
        check("자바스크립트 오류 없음", not errors, errors)

        browser.close()


if __name__ == "__main__":
    sys.exit(main())
