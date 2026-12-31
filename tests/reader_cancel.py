"""Regression: cancel an animated chapter-boundary turn, then turn normally.

Run from the repository root with Playwright/Chrome installed:
    python tests/reader_cancel.py

Uses only the synthetic one-page-first-chapter fixture from reader_perf.
"""
import os
import sys
from playwright.sync_api import sync_playwright
import reader_perf as rp


def main():
    with sync_playwright() as pw:
        browser = pw.chromium.launch(
            channel=os.environ.get("QUILLLEAF_BROWSER_CHANNEL", "chrome"), headless=True, args=["--disable-background-networking"]
        )
        page = rp.setup_page(browser)
        page_errors = []
        page.on("pageerror", lambda e: page_errors.append(str(e)))
        rp.open_page(page, dict(rp.CFG, turnAnim=2))
        result = page.evaluate(
            """async () => {
              const v = document.querySelector('foliate-view'), r = v.renderer;
              const before = {section: r.getContents()[0].index, page: r.page};
              const pending = window.reader('turn', true);
              // A layout render during the 240 ms transform animation cancels it.
              await new Promise(resolve => setTimeout(resolve, 80));
              r.render();
              const cancelledResult = await pending;
              await new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)));
              const afterCancel = {
                section: r.getContents()[0].index, page: r.page,
                turned: __posted.filter(m => m.type === 'turned' && m.value && m.value.changed).length,
              };
              const nextResult = await window.reader('turn', true);
              await new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)));
              const turns = __posted.filter(m => m.type === 'turned' && m.value && m.value.changed);
              const afterNext = {
                section: r.getContents()[0].index, page: r.page,
                turned: turns.length,
                chapterChanged: !!(turns.length && turns.at(-1).value.chapterChanged),
              };
              return {before, cancelledResult, afterCancel, nextResult, afterNext};
            }"""
        )
        browser.close()

    assert not page_errors, page_errors
    assert result["before"]["section"] == 0, result
    assert result["afterCancel"]["section"] == 0, result
    assert result["afterCancel"]["turned"] == 0, result
    assert result["afterNext"]["section"] == 1, result
    assert result["afterNext"]["turned"] == 1, result
    assert result["afterNext"]["chapterChanged"] is True, result
    print(
        "animated cancellation at chapter boundary stayed in chapter, emitted no turn, "
        "released its lock, and the next turn crossed exactly once"
    )


if __name__ == "__main__":
    sys.exit(main())
