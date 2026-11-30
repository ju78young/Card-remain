#!/usr/bin/env python3
"""실기기 증상 재현 — 안드로이드 WebView 다리의 '수신자(this) 규칙'을 흉내 낸다.

안드로이드의 addJavascriptInterface 객체는 메서드를 `obj.method(...)` 로 부를 때만
동작하고, `var f = obj.method; f()` 나 `obj.method.apply(null, ...)` 처럼 수신자를
떼어내면 Chromium 이 다음 오류를 던진다.

    Error invoking appReady: Java bridge method can't be invoked on a non-injected object

app.js 가 이 오류를 삼키면 화면은 '불러오는 중…' 에 멈추고, 문자 분석은
'분석할 수 없습니다' 토스트가 뜬다. 이 스크립트는 그 상태를 그대로 만들어 본다.

    python3 tools/repro_android_bridge.py [--expect-broken|--expect-fixed]
"""
import json
import pathlib
import sys

from playwright.sync_api import sync_playwright

ROOT = pathlib.Path(__file__).resolve().parents[1]
INDEX = ROOT / "app" / "src" / "main" / "assets" / "www" / "index.html"

# 안드로이드 WebView: 메서드는 '주입된 객체'를 수신자로 받아야만 실행된다.
STUB = """
window.__calls = [];
window.__bridgeErrors = [];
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

SMS = "알림\n[Web발신]\nMY COMPANY 1234 승인\n홍*동님\n11/30 08:32\n20,000원 일시불\n뚱이한우국밥"


def main():
    expect = sys.argv[1] if len(sys.argv) > 1 else "--expect-fixed"
    state = json.loads((ROOT / "preview_states.json").read_text(encoding="utf-8"))["main"]
    parsed = json.loads((ROOT / "preview_parsed.json").read_text(encoding="utf-8"))
    stub = STUB.replace("__STATE__", json.dumps(state, ensure_ascii=False)).replace(
        "__PARSED__", json.dumps(parsed, ensure_ascii=False))

    with sync_playwright() as p:
        browser = p.chromium.launch()
        page = browser.new_page(viewport={"width": 412, "height": 915})
        page.add_init_script(stub)
        page.goto(INDEX.as_uri())
        page.wait_for_timeout(500)

        body = page.inner_text("#app")
        stuck = "불러오는 중" in body
        page.click("#openSms")
        page.fill("#smsText", SMS)
        page.click("[data-act='analyze']")
        page.wait_for_timeout(300)
        toast = page.inner_text("#toast") if page.locator("#toast").count() else ""
        analyzed = page.locator("#pAmount").count() == 1
        bridge_calls = page.evaluate("window.__calls.length")

        print(f"초기 화면 고정('불러오는 중…')={stuck} 문자 분석 성공={analyzed} 토스트='{toast}' 다리 호출={bridge_calls}")

        if expect == "--expect-broken":
            ok = stuck and not analyzed
            print("실기기 증상 재현" if ok else "증상이 재현되지 않음")
        else:
            ok = (not stuck) and analyzed
            print("실기기 증상 해결됨" if ok else "아직 고쳐지지 않음")
        browser.close()
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
