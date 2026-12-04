#!/usr/bin/env python3
"""앱 화면(assets/www)을 헤드리스 크로미움으로 그려 미리보기 PNG 를 만든다.

실제 앱과 같은 HTML/CSS/JS 를 쓰고, 상태 JSON 은 앱과 같은 코틀린 코드가 만든
preview_states.json 을 그대로 넣는다. 그래서 미리보기 숫자 = 앱 계산 결과.

    python3 tools/preview.py
"""
import json
import pathlib
import sys

from playwright.sync_api import sync_playwright

ROOT = pathlib.Path(__file__).resolve().parents[1]
INDEX = ROOT / "app" / "src" / "main" / "assets" / "www" / "index.html"
STATES = ROOT / "preview_states.json"


def audit(page):
    """글자 겹침·가로 넘침·잘린 글자·하단 바 가림을 좌표로 확인한다."""
    return page.evaluate(
        """() => {
          const out = { overflowX: document.documentElement.scrollWidth - window.innerWidth,
                        clipped: [], overlapped: [], bottomBarCovers: null, remain: '' };
          const bar = document.querySelector('.bottom-bar');
          const barTop = bar ? bar.getBoundingClientRect().top + window.scrollY : null;

          const texts = [];
          document.querySelectorAll('.week-range,.remain-amount,.cell-value,.day-sub,.day-date,.entry-place,.entry-amount,.pill,.tl-title,.tl-sub,.brand-title,.brand-sub,.add-btn,.exp-label,.exp-sub,.hist-range,.hist-spent,.hist-meta,.tab').forEach(el => {
            if (el.closest('.bottom-bar')) return;
            const r = el.getBoundingClientRect();
            if (r.width > 0) texts.push({ t: (el.textContent||'').trim().slice(0, 22),
                                          x: r.x, y: r.y + window.scrollY, w: r.width, h: r.height,
                                          scroll: el.scrollWidth, client: el.clientWidth });
          });
          out.clipped = texts.filter(e => e.scroll > e.client + 1).map(e => e.t);
          for (let i = 0; i < texts.length; i++) {
            for (let j = i + 1; j < texts.length; j++) {
              const a = texts[i], b = texts[j];
              const ix = Math.min(a.x+a.w, b.x+b.w) - Math.max(a.x, b.x);
              const iy = Math.min(a.y+a.h, b.y+b.h) - Math.max(a.y, b.y);
              if (ix > 1 && iy > 1) out.overlapped.push([a.t, b.t]);
            }
          }
          const last = [...document.querySelectorAll('.day')].pop();
          if (last && barTop !== null) {
            out.bottomBarCovers = (last.getBoundingClientRect().bottom + window.scrollY) - barTop;
          }
          out.remain = (document.querySelector('.remain-amount')||{}).textContent;
          out.buttonClip = [...document.querySelectorAll('.bottom-bar .primary, .bottom-bar .secondary')]
            .filter(el => el.scrollWidth > el.clientWidth + 1)
            .map(el => (el.textContent||'').trim());
          return out;
        }"""
    )


def open_state(browser, state):
    page = browser.new_page(viewport={"width": 412, "height": 915}, device_scale_factor=2)
    errors = []
    page.on("console", lambda m: errors.append(m.text) if m.type == "error" else None)
    page.on("pageerror", lambda e: errors.append(str(e)))
    page.add_init_script("window.__PREVIEW_STATE__ = " + json.dumps(state, ensure_ascii=False) + ";")
    page.goto(INDEX.as_uri())
    page.wait_for_selector(".remain-amount")
    page.wait_for_timeout(320)
    return page, errors


def main():
    states = json.loads(STATES.read_text(encoding="utf-8"))
    failed = False
    with sync_playwright() as p:
        browser = p.chromium.launch()
        for name, state in states.items():
            page, errors = open_state(browser, state)
            result = audit(page)

            # 맨 아래까지 스크롤했을 때 마지막 카드가 하단 바에 가리지 않아야 한다
            page.evaluate("window.scrollTo(0, document.body.scrollHeight)")
            page.wait_for_timeout(120)
            covered = audit(page)["bottomBarCovers"]

            if name == "main":
                page.evaluate("window.scrollTo(0, 0)")
                page.wait_for_timeout(120)
                page.screenshot(path=str(ROOT / "preview_main.png"))
                page.screenshot(path=str(ROOT / "preview_full.png"), full_page=True)
                page.click("#openSms")
                page.fill(
                    "#smsText",
                    "[Web발신]\nMY COMPANY 1234 승인\n홍*동님\n11/30 08:32\n20,000원 일시불\n뚱이한우국밥",
                )
                page.wait_for_timeout(250)
                page.screenshot(path=str(ROOT / "preview_sms.png"))
            if name in ("over", "weekend"):
                page.evaluate("window.scrollTo(0, 0)")
                page.wait_for_timeout(120)
                page.screenshot(path=str(ROOT / f"preview_{name}.png"))

            bad = (result["overflowX"] != 0 or result["clipped"] or result["overlapped"]
                   or result["buttonClip"] or (covered is not None and covered > 1) or errors)
            print(f"[{'FAIL' if bad else ' OK '}] {name}: 잔액={result['remain']} "
                  f"넘침={result['overflowX']} 잘림={result['clipped']} 겹침={result['overlapped']} "
                  f"하단바가림={covered} 버튼잘림={result['buttonClip']} 오류={errors}")
            failed = failed or bad
            page.close()

        # 예산 시트·내역 시트 모양도 한 장씩 남긴다
        page, _ = open_state(browser, states["main"])
        page.click(".sum-btns .ghost-btn")
        page.wait_for_timeout(250)
        page.screenshot(path=str(ROOT / "preview_budget.png"))
        page.close()
        page, _ = open_state(browser, states["main"])
        page.click(".add-mini")
        page.wait_for_timeout(250)
        page.screenshot(path=str(ROOT / "preview_entry.png"))
        page.close()
        page, _ = open_state(browser, states["history"])
        page.click("#tabHistory")
        page.wait_for_timeout(250)
        page.screenshot(path=str(ROOT / "preview_history.png"))
        page.close()
        page, _ = open_state(browser, states["main"])
        page.click(".entry")
        page.wait_for_timeout(250)
        page.screenshot(path=str(ROOT / "preview_entry_edit.png"))
        page.close()
        page, _ = open_state(browser, states["main"])
        page.click(".receipt-add")
        page.wait_for_timeout(250)
        page.screenshot(path=str(ROOT / "preview_receipt_source.png"))
        page.close()
        page, _ = open_state(browser, states["main"])
        page.click("[data-act='exportPdf']")
        page.wait_for_timeout(250)
        page.screenshot(path=str(ROOT / "preview_pdf_options.png"))
        page.close()
        page, _ = open_state(browser, states["main"])
        page.click("#openEntry")
        page.wait_for_timeout(250)
        page.screenshot(path=str(ROOT / "preview_manual.png"))
        page.close()
        browser.close()

    print("saved:", ROOT / "preview_main.png")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
