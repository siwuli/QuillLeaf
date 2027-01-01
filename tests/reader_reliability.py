"""Reader reliability and gesture regressions using only the synthetic fixture.

Run from the repository root after building nothing:
    python tests/reader_reliability.py
"""
from __future__ import annotations

import argparse
import json
import random
from pathlib import Path

from PIL import Image, ImageChops
from playwright.sync_api import sync_playwright

import reader_perf as rp

OUT = rp.ROOT / "build/reliability"


def setup_touch_page(browser):
    context = browser.new_context(
        has_touch=True, device_scale_factor=1, service_workers="block"
    )
    page = context.new_page()
    page.route("**/*", rp.route)
    page.add_init_script(
        "window.msgs=[];window.__posted=[];"
        "window.Siwu={post:s=>{const m=JSON.parse(s);"
        "msgs.push(m);__posted.push({type:m.type,value:m.value,t:performance.now()});}}"
    )
    page.add_init_script("(" + rp.PAGE_HELPERS + ")()")
    page.set_viewport_size(dict(width=360, height=578))
    return page, context


def page_state(page):
    return page.evaluate(
        """() => {
          const v = document.querySelector('foliate-view'), r = v.renderer;
          const places = msgs.filter(m => m.type === 'place');
          const saved = places.filter(m => m.value.save);
          return {
            section: r.getContents()[0]?.index,
            page: r.page, pages: r.pages - 2,
            cfi: v.lastLocation?.cfi,
            last: places.at(-1)?.value,
            saved: saved.at(-1)?.value,
            saves: saved.length,
            turns: msgs.filter(m => m.type === 'turned' && m.value.changed).length,
            bars: msgs.filter(m => m.type === 'bar').length,
          };
        }"""
    )


def scroll_to_c2(page, turns=2):
    rp.jump(page, "c2.xhtml")
    for _ in range(turns):
        page.evaluate("reader('turn', true)")
    page.wait_for_timeout(220)
    page.evaluate("msgs.length = 0; __posted.length = 0")


def one_hand_checks(page):
    """A single tap must flip from either side without an opening-menu tap.

    One-hand layout: both outer zones are "next"; the center (including its
    bottom) opens controls; only the same-side bottom corner is "previous".
    """
    width, height = 360, 578
    checks = []

    for hand in ("right", "left"):
        rp.open_page(page, dict(rp.CFG, oneHand=True, hand=hand, turnAnim=0))
        scroll_to_c2(page, 2)
        base = page_state(page)
        assert base["page"] >= 3, base

        # Side taps anywhere in the reading area advance exactly once. The old
        # y < 0.38 branch opened the menu here and forced a second tap.
        for label, x, y in (
            ("top-left", 16, 34),
            ("top-right", width - 16, 34),
            ("mid-left", 24, height // 2),
            ("mid-right", width - 24, height // 2),
        ):
            before = page_state(page)
            page.mouse.click(x, y)
            page.wait_for_timeout(170)
            after = page_state(page)
            assert after["turns"] == before["turns"] + 1 and after["bars"] == before["bars"], (
                label, hand, before, after
            )
            assert after["page"] == before["page"] + 1, (label, hand, before, after)
            checks.append({"hand": hand, "target": label, "from": before["page"], "to": after["page"]})

        # Center and bottom-center are the reachable controls targets.
        for label, x, y in (
            ("center", width // 2, height // 2),
            ("bottom-center", width // 2, height - 16),
        ):
            before = page_state(page)
            page.mouse.click(x, y)
            page.wait_for_timeout(120)
            after = page_state(page)
            assert after["bars"] == before["bars"] + 1 and after["turns"] == before["turns"], (
                label, hand, before, after
            )
            page.keyboard.press("Escape")
            page.wait_for_timeout(80)
            checks.append({"hand": hand, "target": label, "bars": after["bars"] - before["bars"]})

        # The same-side lower corner is a real, single-tap previous control;
        # the mirrored lower corner remains next.
        prev_x = width - 12 if hand == "right" else 12
        mirror_x = width - prev_x
        before = page_state(page)
        page.mouse.click(prev_x, height - 10)
        page.wait_for_timeout(170)
        after = page_state(page)
        assert after["turns"] == before["turns"] + 1 and after["page"] == before["page"] - 1, (
            "same-side previous corner", hand, before, after
        )
        checks.append({"hand": hand, "target": "previous-corner", "from": before["page"], "to": after["page"]})
        before = page_state(page)
        page.mouse.click(mirror_x, height - 10)
        page.wait_for_timeout(170)
        after = page_state(page)
        assert after["turns"] == before["turns"] + 1 and after["page"] == before["page"] + 1, (
            "mirrored previous corner must be next", hand, before, after
        )
        checks.append({"hand": hand, "target": "mirrored-corner-next", "from": before["page"], "to": after["page"]})

    # Legacy enabled config maps to right-hand without a second click.
    rp.open_page(page, dict(rp.CFG, oneHand=True, turnAnim=0))
    scroll_to_c2(page, 3)
    before = page_state(page)
    page.mouse.click(16, 34)
    page.wait_for_timeout(170)
    after = page_state(page)
    assert after["page"] == before["page"] + 1 and after["turns"] == before["turns"] + 1, (before, after)
    checks.append({"hand": "legacy", "target": "top-left", "from": before["page"], "to": after["page"]})

    # Ordinary mode keeps the default left/center/right zones.
    rp.open_page(page, dict(rp.CFG, turnAnim=0))
    scroll_to_c2(page, 2)
    before = page_state(page)
    page.mouse.click(18, height // 2)
    page.wait_for_timeout(170)
    after = page_state(page)
    assert after["page"] == before["page"] - 1 and after["turns"] == before["turns"] + 1, (before, after)
    before = page_state(page)
    page.mouse.click(width // 2, height // 2)
    page.wait_for_timeout(100)
    after = page_state(page)
    assert after["bars"] == before["bars"] + 1 and after["turns"] == before["turns"], (before, after)
    page.keyboard.press("Escape")
    page.wait_for_timeout(80)
    before = page_state(page)
    page.mouse.click(width - 18, height // 2)
    page.wait_for_timeout(170)
    after = page_state(page)
    assert after["page"] == before["page"] + 1 and after["turns"] == before["turns"] + 1, (before, after)
    checks.append({"hand": "off", "default-zones": True})

    # Reverse exchange still works in ordinary mode.
    rp.open_page(page, dict(rp.CFG, reverse=True, turnAnim=0))
    scroll_to_c2(page, 2)
    before = page_state(page)
    page.mouse.click(18, height // 2)
    page.wait_for_timeout(170)
    after = page_state(page)
    assert after["page"] == before["page"] + 1 and after["turns"] == before["turns"] + 1, (before, after)
    checks.append({"hand": "off", "reverse": True})

    # Touch taps produce one action, not a touch + synthesized click pair. The
    # center must not accidentally start a turn while the menu is opening.
    rp.open_page(page, dict(rp.CFG, oneHand=True, hand="right", turnAnim=0))
    scroll_to_c2(page, 2)
    before = page_state(page)
    page.touchscreen.tap(width - 20, height // 2)
    page.wait_for_timeout(260)
    after = page_state(page)
    assert after["turns"] == before["turns"] + 1 and after["page"] == before["page"] + 1, (before, after)
    page.touchscreen.tap(12, 20)
    page.wait_for_timeout(260)
    after2 = page_state(page)
    assert after2["turns"] == after["turns"] + 1 and after2["page"] == after["page"] + 1, (after, after2)
    checks.append({"touch": "two side taps", "turns": after2["turns"] - before["turns"]})

    return checks


def wait_nav_idle(page, timeout=10000):
    page.wait_for_function(
        """() => {
          const s = readerNavState();
          return !s.active && !s.pendingSeek && s.queuedTurns === 0 &&
                 !s.running && !s.recovering;
        }""",
        timeout=timeout,
    )


def nav_checks(page):
    """Page turns stay ordered and progress commits only once per settled turn."""
    report = {}
    config = dict(rp.CFG, turnAnim=0)

    # 100 rapid alternating turns: every call must settle, with one save and
    # one completed turn each, and the final live CFI must equal the last save.
    rp.open_page(page, config)
    page.evaluate(
        """async () => {
          for (let i = 0; i < 4; i++) await reader('turn', true);
          msgs.length = 0; __posted.length = 0;
        }"""
    )
    rapid = page.evaluate(
        """async () => {
          const v = document.querySelector('foliate-view'), r = v.renderer;
          const initial = {section: r.getContents()[0].index, page: r.page, cfi: v.lastLocation?.cfi};
          const dirs = Array.from({length: 100}, (_, i) => i % 2 === 0);
          const results = await Promise.all(dirs.map(d => reader('turn', d)));
          await new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)));
          const saves = msgs.filter(m => m.type === 'place' && m.value.save);
          const turns = msgs.filter(m => m.type === 'turned' && m.value.changed);
          return {
            results, initial, saves: saves.map(m => ({cfi: m.value.cfi, page: m.value.page})),
            turns: turns.map(m => ({cfi: m.value.cfi, page: m.value.page})),
            final: {section: r.getContents()[0].index, page: r.page, cfi: v.lastLocation?.cfi},
            nav: readerNavState(),
          };
        }"""
    )
    assert len(rapid["results"]) == 100 and all(rapid["results"]), rapid["results"]
    assert len(rapid["saves"]) == 100 and len(rapid["turns"]) == 100, (len(rapid["saves"]), len(rapid["turns"]))
    assert rapid["final"]["cfi"] == rapid["initial"]["cfi"], (rapid["initial"], rapid["final"])
    assert rapid["final"]["page"] == rapid["initial"]["page"] and rapid["final"]["section"] == rapid["initial"]["section"], rapid
    assert rapid["saves"][-1]["cfi"] == rapid["turns"][-1]["cfi"] == rapid["final"]["cfi"], rapid
    assert rapid["nav"]["active"] is None and rapid["nav"]["queuedTurns"] == 0
    report["rapid_alternating_100"] = {
        "turns": len(rapid["turns"]), "saves": len(rapid["saves"]),
        "initial_page": rapid["initial"]["page"], "final_page": rapid["final"]["page"],
        "cfi_round_trip": rapid["final"]["cfi"] == rapid["initial"]["cfi"],
    }
    print("100 rapid alternating turns: 100 settles, 100 saves, exact round-trip", flush=True)

    # Rapid chapter crossings in both directions, all queued before awaiting.
    rp.open_page(page, config)
    crossings = page.evaluate(
        """async () => {
          const v = document.querySelector('foliate-view'), r = v.renderer;
          const initial = {section: r.getContents()[0].index, page: r.page, cfi: v.lastLocation?.cfi};
          const forward = await Promise.all([reader('turn', true), reader('turn', true), reader('turn', true)]);
          await new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)));
          const afterForward = {section: r.getContents()[0].index, page: r.page, cfi: v.lastLocation?.cfi};
          const backward = await Promise.all([reader('turn', false), reader('turn', false), reader('turn', false)]);
          await new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)));
          const saves = msgs.filter(m => m.type === 'place' && m.value.save);
          const turns = msgs.filter(m => m.type === 'turned' && m.value.changed);
          return {
            initial, afterForward, forward, backward,
            final: {section: r.getContents()[0].index, page: r.page, cfi: v.lastLocation?.cfi},
            saves: saves.map(m => ({cfi: m.value.cfi, section: m.value.section})),
            turns: turns.map(m => ({cfi: m.value.cfi, section: m.value.section, chapterChanged: m.value.chapterChanged})),
            nav: readerNavState(),
          };
        }"""
    )
    assert all(crossings["forward"]) and all(crossings["backward"]), crossings
    assert crossings["initial"]["section"] == 0 and crossings["afterForward"]["section"] == 2, crossings
    assert crossings["afterForward"]["page"] == 2, crossings
    assert crossings["final"]["section"] == 0 and crossings["final"]["page"] == 1, crossings
    assert len(crossings["saves"]) == 6 and len(crossings["turns"]) == 6, crossings
    assert [row["section"] for row in crossings["saves"]] == [1, 2, 2, 2, 1, 0], crossings["saves"]
    assert [row["chapterChanged"] for row in crossings["turns"]] == [True, True, False, False, True, True], crossings["turns"]
    assert crossings["saves"][-1]["cfi"] == crossings["turns"][-1]["cfi"] == crossings["final"]["cfi"], crossings
    assert crossings["nav"]["active"] is None and crossings["nav"]["queuedTurns"] == 0
    report["rapid_chapter_crossings"] = {
        "forward": crossings["forward"], "backward": crossings["backward"],
        "sections": [row["section"] for row in crossings["saves"]],
        "final_section": crossings["final"]["section"], "final_page": crossings["final"]["page"],
        "saves": len(crossings["saves"]), "turns": len(crossings["turns"]),
    }
    print("rapid chapter crossings: 0 -> 2 -> 0 with 6 exact commits", flush=True)

    # A hung turn must time out, recover to the confirmed CFI without saving,
    # release the coordinator, and allow the next turn to work.
    rp.open_page(page, config)
    scroll_to_c2(page, 4)
    hang = page.evaluate(
        """async () => {
          const v = document.querySelector('foliate-view');
          const beforeRenderer = v.renderer;
          const before = {section: beforeRenderer.getContents()[0].index, page: beforeRenderer.page,
            cfi: v.lastLocation?.cfi};
          const original = v.next.bind(v);
          let first = true;
          v.next = function(...args) {
            if (first) { first = false; return new Promise(() => {}); }
            return original(...args);
          };
          msgs.length = 0; __posted.length = 0;
          const started = performance.now();
          const timedOutResult = await reader('turn', true);
          const elapsed = performance.now() - started;
          await new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)));
          const recoveredRenderer = v.renderer;
          const recovered = {
            section: recoveredRenderer.getContents()[0].index, page: recoveredRenderer.page,
            cfi: v.lastLocation?.cfi,
            saves: msgs.filter(m => m.type === 'place' && m.value.save).length,
            turns: msgs.filter(m => m.type === 'turned' && m.value.changed).length,
            nav: readerNavState(),
          };
          msgs.length = 0; __posted.length = 0;
          const nextResult = await reader('turn', true);
          await new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)));
          const afterRenderer = v.renderer;
          return {
            before, timedOutResult, elapsed, recovered, nextResult,
            after: {section: afterRenderer.getContents()[0].index, page: afterRenderer.page,
              cfi: v.lastLocation?.cfi,
              saves: msgs.filter(m => m.type === 'place' && m.value.save).length,
              turns: msgs.filter(m => m.type === 'turned' && m.value.changed).length},
            nav: readerNavState(),
          };
        }"""
    )
    assert hang["timedOutResult"] is False, hang
    assert hang["elapsed"] < 8000, hang
    assert hang["recovered"]["section"] == hang["before"]["section"], hang
    assert hang["recovered"]["page"] == hang["before"]["page"], hang
    assert hang["recovered"]["cfi"] == hang["before"]["cfi"], hang
    assert hang["recovered"]["saves"] == hang["recovered"]["turns"] == 0, hang
    assert hang["recovered"]["nav"]["active"] is None and not hang["recovered"]["nav"]["fatal"], hang
    assert hang["nextResult"] is True and hang["after"]["page"] == hang["before"]["page"] + 1, hang
    assert hang["after"]["saves"] == hang["after"]["turns"] == 1, hang
    report["hung_turn_recovery"] = {
        "elapsed_ms": round(hang["elapsed"], 1), "restored_page": hang["recovered"]["page"],
        "saves_after_failure": hang["recovered"]["saves"], "next_turn": hang["nextResult"],
    }
    print("hung page turn recovered in %.0f ms; saved position unchanged; next turn works" % hang["elapsed"], flush=True)

    # A hung seek also recovers and does not move the saved position.
    hang_seek = page.evaluate(
        """async () => {
          const v = document.querySelector('foliate-view');
          const beforeRenderer = v.renderer;
          const before = {section: beforeRenderer.getContents()[0].index, page: beforeRenderer.page,
            cfi: v.lastLocation?.cfi};
          const original = v.goTo.bind(v);
          let first = true;
          v.goTo = function(...args) {
            if (first) { first = false; return new Promise(() => {}); }
            return original(...args);
          };
          msgs.length = 0; __posted.length = 0;
          const started = performance.now();
          const failed = await reader('jump', 'c1.xhtml');
          const elapsed = performance.now() - started;
          await new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)));
          const recoveredRenderer = v.renderer;
          const recovered = {
            section: recoveredRenderer.getContents()[0].index, page: recoveredRenderer.page,
            cfi: v.lastLocation?.cfi,
            saves: msgs.filter(m => m.type === 'place' && m.value.save).length,
            turns: msgs.filter(m => m.type === 'turned' && m.value.changed).length,
            nav: readerNavState(),
          };
          msgs.length = 0; __posted.length = 0;
          const retried = await reader('jump', 'c1.xhtml');
          await new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)));
          const afterRenderer = v.renderer;
          return {
            before, failed, elapsed, recovered, retried,
            after: {section: afterRenderer.getContents()[0].index, page: afterRenderer.page,
              cfi: v.lastLocation?.cfi,
              saves: msgs.filter(m => m.type === 'place' && m.value.save).length,
              turns: msgs.filter(m => m.type === 'turned' && m.value.changed).length},
            nav: readerNavState(),
          };
        }"""
    )
    assert hang_seek["failed"] is False, hang_seek
    assert hang_seek["elapsed"] < 9000, hang_seek
    assert hang_seek["recovered"]["section"] == hang_seek["before"]["section"], hang_seek
    assert hang_seek["recovered"]["cfi"] == hang_seek["before"]["cfi"], hang_seek
    assert hang_seek["recovered"]["saves"] == hang_seek["recovered"]["turns"] == 0, hang_seek
    assert hang_seek["recovered"]["nav"]["active"] is None and not hang_seek["recovered"]["nav"]["fatal"], hang_seek
    assert hang_seek["retried"] is True and hang_seek["after"]["section"] == 1, hang_seek
    assert hang_seek["after"]["saves"] == 1 and hang_seek["after"]["turns"] == 0, hang_seek
    report["hung_seek_recovery"] = {
        "elapsed_ms": round(hang_seek["elapsed"], 1),
        "restored_cfi": hang_seek["recovered"]["cfi"] == hang_seek["before"]["cfi"],
        "saves_after_failure": hang_seek["recovered"]["saves"], "retried_seek": hang_seek["retried"],
    }
    print("hung seek recovered in %.0f ms; saved position unchanged; retry commits" % hang_seek["elapsed"], flush=True)

    # An exception from the engine must not leave the cursor busy or publish.
    error_case = page.evaluate(
        """async () => {
          const v = document.querySelector('foliate-view');
          const beforeRenderer = v.renderer;
          const before = {section: beforeRenderer.getContents()[0].index, page: beforeRenderer.page,
            cfi: v.lastLocation?.cfi};
          const original = v.next.bind(v);
          let first = true;
          v.next = async function(...args) {
            if (first) { first = false; throw new Error('injected navigation failure'); }
            return original(...args);
          };
          msgs.length = 0; __posted.length = 0;
          const failed = await reader('turn', true);
          await new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)));
          const recoveredRenderer = v.renderer;
          const recovered = {
            section: recoveredRenderer.getContents()[0].index, page: recoveredRenderer.page,
            cfi: v.lastLocation?.cfi,
            saves: msgs.filter(m => m.type === 'place' && m.value.save).length,
            turns: msgs.filter(m => m.type === 'turned' && m.value.changed).length,
            nav: readerNavState(),
          };
          const nextResult = await reader('turn', true);
          await new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)));
          return {before, failed, recovered, nextResult,
            after: {section: v.renderer.getContents()[0].index, page: v.renderer.page,
              cfi: v.lastLocation?.cfi,
              saves: msgs.filter(m => m.type === 'place' && m.value.save).length,
              turns: msgs.filter(m => m.type === 'turned' && m.value.changed).length}};
        }"""
    )
    assert error_case["failed"] is False, error_case
    assert error_case["recovered"]["cfi"] == error_case["before"]["cfi"], error_case
    assert error_case["recovered"]["saves"] == error_case["recovered"]["turns"] == 0, error_case
    assert error_case["recovered"]["nav"]["active"] is None and not error_case["recovered"]["nav"]["fatal"], error_case
    assert error_case["nextResult"] is True, error_case
    assert error_case["after"]["saves"] >= 1 and error_case["after"]["turns"] >= 1, error_case
    report["engine_error_recovery"] = {
        "failed_turn": error_case["failed"],
        "restored": error_case["recovered"]["cfi"] == error_case["before"]["cfi"],
        "next_turn": error_case["nextResult"],
        "busy_left": error_case["recovered"]["nav"]["active"] is not None,
    }
    print("engine exception recovered to the same CFI; next turn works", flush=True)
    return report


FRACTION_EXPECT_JS = """fraction => {
  const v = document.querySelector('foliate-view'), r = v.renderer;
  const f = Math.min(.999999, Math.max(0, fraction));
  const resolved = v.resolveNavigation({fraction: f});
  const pages = r.pages - 2;
  const starts = v.getSectionFractions();
  const start = starts[resolved.index], end = starts[resolved.index + 1] ?? 1;
  const expectedPage = Math.round(resolved.anchor * (pages - 1)) + 1;
  return {
    index: resolved.index, anchor: resolved.anchor, expectedPage,
    expectedFraction: start + ((expectedPage - 1) / pages) * (end - start),
    section: v.lastLocation?.section?.current, page: r.page, pages,
    fraction: v.lastLocation?.fraction, cfi: v.lastLocation?.cfi,
  };
}"""


def seek_checks(page):
    """30 random seeks, including repeated seeks during a turn and boundaries."""
    rng = random.Random(20270101)
    targets = [0.0, 1.0, 0.01, 0.99, 0.5, 0.25, 0.75, 0.33, 0.67]
    targets += [round(rng.random(), 4) for _ in range(21)]
    assert len(targets) == 30
    records = []
    total_stalled = 0

    rp.open_page(page, dict(rp.CFG, turnAnim=0))
    rp.jump(page, "c2.xhtml")
    for _ in range(3):
        page.evaluate("reader('turn', true)")
    page.wait_for_timeout(180)

    for i, target in enumerate(targets):
        alt = targets[(i + 7) % len(targets)]
        kind = i % 3
        final = min(target, 0.86) if kind == 1 else target
        result = page.evaluate(
            """async ({kind, final, alt}) => {
              const v = document.querySelector('foliate-view');
              msgs.length = 0; __posted.length = 0;
              let turnResult = null, altResult = null, result = null, originalNext = null;
              if (kind === 0) {
                originalNext = v.next.bind(v);
                v.next = async function(...args) {
                  await new Promise(resolve => setTimeout(resolve, 160));
                  return originalNext(...args);
                };
                const turn = reader('turn', true);
                const stale = reader('fraction', alt);
                result = await reader('fraction', final);
                [turnResult, altResult] = await Promise.all([turn, stale]);
                v.next = originalNext;
              } else if (kind === 1) {
                const stale = reader('fraction', alt);
                result = await reader('fraction', final);
                turnResult = await reader('turn', true);
                altResult = await stale;
              } else {
                result = await reader('fraction', final);
              }
              await new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)));
              const saves = msgs.filter(m => m.type === 'place' && m.value.save)
                .map(m => ({kind: m.value.navKind || '', cfi: m.value.cfi, page: m.value.page,
                            percentage: m.value.percentage, section: m.value.section}));
              const turns = msgs.filter(m => m.type === 'turned' && m.value.changed)
                .map(m => ({cfi: m.value.cfi, section: m.value.section}));
              return {result, turnResult, altResult, saves, turns, nav: readerNavState(),
                live: v.lastLocation?.cfi, section: v.lastLocation?.section?.current};
            }""",
            {"kind": kind, "final": final, "alt": alt},
        )
        wait_nav_idle(page)
        if result["nav"]["active"] is not None or result["nav"]["pendingSeek"] is not None:
            total_stalled += 1
        assert result["result"] is True, (i, kind, final, result)
        assert result["nav"]["active"] is None and result["nav"]["queuedTurns"] == 0, (i, result["nav"])
        fraction_saves = [s for s in result["saves"] if s["kind"] == "fraction"]
        assert len(fraction_saves) == 1, (i, kind, final, result["saves"])
        if kind == 0:
            assert result["turnResult"] is False and result["altResult"] is False, (i, result)
            assert result["saves"] and result["saves"][-1]["kind"] == "fraction", (i, result["saves"])
            assert not any(s["kind"] == "turn" for s in result["saves"]), (i, result["saves"])
            assert result["turns"] == [], (i, result["turns"])
        elif kind == 1:
            assert result["turnResult"] is True and result["altResult"] is False, (i, result)
            assert [s["kind"] for s in result["saves"]] == ["fraction", "turn"], (i, result["saves"])
            assert result["saves"][-1]["cfi"] == result["live"], (i, result)
            assert len(result["turns"]) == 1 and result["turns"][0]["cfi"] == result["live"], (i, result)
        else:
            assert result["saves"] and result["saves"][-1]["kind"] == "fraction", (i, result["saves"])
            assert result["turns"] == [], (i, result["turns"])
        if kind == 1:
            assert result["saves"][-1]["cfi"] == result["live"], (i, result)
        else:
            assert fraction_saves[0]["cfi"] == result["live"], (i, result)
        if kind != 1:
            expect = page.evaluate(FRACTION_EXPECT_JS, final)
            assert result["section"] == expect["section"] == expect["index"], (i, final, expect, result)
            assert expect["page"] == expect["expectedPage"], (i, final, expect)
            assert abs(expect["fraction"] - expect["expectedFraction"]) < 0.03, (i, final, expect)
            records.append({
                "i": i, "kind": kind, "target": final, "section": result["section"],
                "page": expect["page"], "expected_page": expect["expectedPage"],
                "fraction": expect["fraction"], "expected_fraction": expect["expectedFraction"],
                "live": result["live"], "commits": len(fraction_saves),
            })
        else:
            records.append({
                "i": i, "kind": kind, "target": final, "commits": len(fraction_saves),
                "order": [s["kind"] for s in result["saves"]], "live": result["live"],
            })
    assert total_stalled == 0
    final_nav = page.evaluate("readerNavState()")
    assert final_nav["active"] is None and final_nav["pendingSeek"] is None and final_nav["queuedTurns"] == 0, final_nav
    print("30 randomized seeks: repeated seeks during turns, boundaries and seeks followed by a turn passed", flush=True)
    return records


def region_difference(first, second, box):
    a = Image.open(first).convert("RGB").crop(box)
    b = Image.open(second).convert("RGB").crop(box)
    diff = ImageChops.difference(a, b).convert("L")
    values = list(diff.getdata())
    return sum(1 for value in values if value > 10) / max(1, len(values))


def animation_checks(page):
    """None/Cover/Slide are real, distinct, directional and interruptible."""
    anim_dir = OUT / "anim"
    anim_dir.mkdir(parents=True, exist_ok=True)
    # Narrow outer strips remain untouched long enough to observe Cover's
    # stationary page without including the incoming overlay.
    left_box = (20, 30, 80, 548)
    right_box = (280, 30, 340, 548)
    report = {}
    page.emulate_media(reduced_motion="no-preference")

    def prepare(config, warm=False):
        rp.open_page(page, config)
        page.evaluate(
            """async () => {
              await reader('jump', 'c2.xhtml');
              for (let i = 0; i < 5; i++) await reader('turn', true);
            }"""
        )
        page.wait_for_timeout(140)
        if warm:
            page.evaluate("async () => { await reader('turn', true); await reader('turn', false); }")
            page.wait_for_timeout(100)
        page.evaluate("msgs.length = 0; __posted.length = 0")

    def transition(page):
        return page.evaluate(
            """() => {
              const v = document.querySelector('foliate-view');
              return {
                ...(v.renderer.transitionState?.() || {}),
                state: readerNavState(),
                page: v.renderer.page,
                section: v.renderer.getContents()[0]?.index,
                cfi: v.lastLocation?.cfi,
              };
            }"""
        )

    # None: ten turns, no render animation, one commit each.
    prepare(dict(rp.CFG, turnAnim=0))
    none_rows = []
    start_none = page_state(page)
    for i in range(10):
        forward = i % 2 == 0
        page.evaluate("forward => { window.__nonePending = reader('turn', forward); }", forward)
        result = page.evaluate("async () => { const r = await window.__nonePending; await new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve))); return r; }")
        now = transition(page)
        assert result is True and now["animation"] is False and now["ghostDisplay"] == "none", (i, now)
        assert now["clipPath"] == "none" and now["mode"] == "none" and now["animated"] is False, (i, now)
        none_rows.append({"i": i, "forward": forward, "page": now["page"], "animation": now["animation"]})
    wait_nav_idle(page)
    none_end = page_state(page)
    assert none_end["turns"] == 10 and none_end["saves"] == 10, none_end
    assert none_end["page"] == start_none["page"], (start_none, none_end)
    page.screenshot(path=str(anim_dir / "none-before.png"))
    page.evaluate("async () => { await reader('turn', true); }")
    page.wait_for_timeout(80)
    page.screenshot(path=str(anim_dir / "none-after.png"))
    report["none"] = {"turns": len(none_rows), "saves": none_end["saves"], "final_page": none_end["page"]}
    print("None: 10 turns, zero transition animation/ghost, 10 commits", flush=True)

    for mode, label in ((1, "cover"), (2, "slide")):
        prepare(dict(rp.CFG, turnAnim=mode), warm=True)
        start = page_state(page)
        rows = []
        for i in range(10):
            forward = i % 2 == 0
            before_path = anim_dir / f"{label}-{i:02d}-before.png"
            mid_path = anim_dir / f"{label}-{i:02d}-mid.png"
            page.screenshot(path=str(before_path), animations="allow")
            page.evaluate("forward => { window.__animPending = reader('turn', forward); }", forward)
            page.wait_for_function(
                "() => document.querySelector('foliate-view').renderer.transitionState?.().animation === true",
                timeout=3000,
            )
            # Freeze the real browser animation at 25% for a deterministic
            # screenshot. This does not alter the product's animation code.
            page.evaluate(
                """() => {
                  const v = document.querySelector('foliate-view');
                  const frame = v.renderer.getContents()[0].doc.defaultView.frameElement;
                  const animations = frame.parentElement.getAnimations();
                  for (const animation of animations) {
                    const duration = Number(animation.effect?.getComputedTiming().duration) || 0;
                    animation.pause();
                    if (duration > 0) animation.currentTime = duration * 0.25;
                  }
                }"""
            )
            page.wait_for_timeout(12)
            mid = transition(page)
            page.screenshot(path=str(mid_path), animations="allow")
            page.evaluate(
                """() => {
                  const v = document.querySelector('foliate-view');
                  const frame = v.renderer.getContents()[0].doc.defaultView.frameElement;
                  for (const animation of frame.parentElement.getAnimations()) animation.play();
                }"""
            )
            result = page.evaluate(
                """async () => {
                  const result = await window.__animPending;
                  await new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)));
                  return result;
                }"""
            )
            after = transition(page)
            diff_left = region_difference(before_path, mid_path, left_box)
            diff_right = region_difference(before_path, mid_path, right_box)
            assert result is True, (mode, i, after)
            assert mid["animation"] is True, (label, i, mid)
            assert abs(mid["tx"]) > 2, (label, i, mid)
            assert after["animation"] is False and after["ghostDisplay"] == "none", (label, i, after)
            assert after["clipPath"] == "none" and after["locked"] is False, (label, i, after)
            expected_page = start["page"] + (1 if forward else 0)
            assert after["page"] == expected_page, (label, i, forward, start, after, expected_page)
            if mode == 1:
                assert mid["ghostDisplay"] == "block" and mid["clipPath"] != "none", (label, i, mid)
                assert mid["tx"] > 0 if forward else mid["tx"] < 0, (label, i, forward, mid)
                if forward:
                    assert diff_left < 0.02 and diff_right > 0.02, (label, i, forward, diff_left, diff_right)
                else:
                    assert diff_right < 0.02 and diff_left > 0.02, (label, i, forward, diff_left, diff_right)
            else:
                assert mid["ghostDisplay"] == "none" and mid["clipPath"] == "none", (label, i, mid)
                assert mid["tx"] < 0 if forward else mid["tx"] > 0, (label, i, forward, mid)
                assert diff_left > 0.02 and diff_right > 0.02, (label, i, diff_left, diff_right)
            rows.append({
                "i": i, "forward": forward, "before": start["page"], "page": after["page"],
                "mid_tx": round(mid["tx"], 2), "mid_ty": round(mid["ty"], 2),
                "ghost": mid["ghostDisplay"], "clip": mid["clipPath"], "animation": mid["animation"],
                "diff_left": round(diff_left, 4), "diff_right": round(diff_right, 4),
                "before_shot": before_path.name, "mid_shot": mid_path.name,
            })
        wait_nav_idle(page)
        end = page_state(page)
        assert end["turns"] == 10 and end["saves"] == 10, (label, end)
        assert end["page"] == start["page"], (label, start, end)
        assert end["cfi"] == start["cfi"], (label, start, end)
        report[label] = {"rows": rows, "turns": end["turns"], "saves": end["saves"], "final_page": end["page"]}
        print(f"{label}: 10 directional turns, stationary-side/difference screenshots and positions passed", flush=True)

    # Real instant cuts: E Ink selected mode 1/2, reduced motion via media or
    # native flag, static pages, scroll mode, and the explicit None mode.
    forced_cases = []
    for label, config, reduced in (
        ("eink_cover", dict(rp.CFG, eink=True, turnAnim=1), False),
        ("eink_slide", dict(rp.CFG, eink=True, turnAnim=2), False),
        ("reduce_media_cover", dict(rp.CFG, turnAnim=1), True),
        ("reduce_media_slide", dict(rp.CFG, turnAnim=2), True),
        ("reduce_native", dict(rp.CFG, turnAnim=1, reduceMotion=True), False),
        ("static_slide", dict(rp.CFG, fastPages=True, turnAnim=2), False),
    ):
        page.emulate_media(reduced_motion="reduce" if reduced else "no-preference")
        rp.open_page(page, config)
        page.evaluate("async () => { await reader('jump', 'c2.xhtml'); for (let i = 0; i < 2; i++) await reader('turn', true); }")
        page.wait_for_timeout(130)
        page.evaluate("msgs.length = 0; __posted.length = 0")
        attr = transition(page)
        assert attr["mode"] == "none" and attr["animated"] is False and attr["duration"] == "0", (label, attr)
        start_page = attr["page"]
        page.evaluate("() => { window.__forcedPending = reader('turn', true); }")
        page.wait_for_timeout(18)
        mid = transition(page)
        assert mid["animation"] is False and mid["ghostDisplay"] == "none" and mid["clipPath"] == "none", (label, mid)
        result = page.evaluate(
            """async () => {
              const result = await window.__forcedPending;
              await new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)));
              return result;
            }"""
        )
        end = transition(page)
        assert result is True and end["page"] == start_page + 1, (label, start_page, end, result)
        forced_cases.append({"label": label, "mode": attr["mode"], "animation_mid": mid["animation"],
                             "page": end["page"], "saved": page_state(page)["saves"]})
    page.emulate_media(reduced_motion="no-preference")

    # Scroll mode has no page-transition choice in the actual effective state.
    rp.open_page(page, dict(rp.CFG, scroll=True, turnAnim=2))
    page.wait_for_timeout(100)
    scroll_state = transition(page)
    assert scroll_state["mode"] == "none" and scroll_state["animated"] is False, scroll_state
    forced_cases.append({"label": "scroll_slide_hidden", "mode": scroll_state["mode"],
                         "animation_mid": scroll_state["animation"]})
    report["forced_instant"] = forced_cases
    print("E Ink, reduced motion, static pages and scroll mode all use real instant cuts", flush=True)

    # Interrupt a running animated turn with an explicit seek. The older turn
    # must not publish or block the latest target; the replay target commits once.
    interruptions = {}
    for mode, label in ((1, "cover"), (2, "slide")):
        prepare(dict(rp.CFG, turnAnim=mode), warm=True)
        result = page.evaluate(
            """async () => {
              const v = document.querySelector('foliate-view');
              msgs.length = 0; __posted.length = 0;
              const turn = reader('turn', true);
              await new Promise(resolve => {
                const timer = setInterval(() => {
                  if (v.renderer.transitionState?.().animation) { clearInterval(timer); resolve(); }
                }, 3);
                setTimeout(() => { clearInterval(timer); resolve(); }, 2500);
              });
              const seek = reader('fraction', 0.5);
              const [turnResult, seekResult] = await Promise.all([turn, seek]);
              await new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)));
              const saves = msgs.filter(m => m.type === 'place' && m.value.save)
                .map(m => ({kind: m.value.navKind || '', cfi: m.value.cfi, page: m.value.page}));
              const turns = msgs.filter(m => m.type === 'turned' && m.value.changed).length;
              return {turnResult, seekResult, saves, turns, live: v.lastLocation?.cfi,
                state: readerNavState(), transition: v.renderer.transitionState?.()};
            }"""
        )
        wait_nav_idle(page)
        assert result["seekResult"] is True, (label, result)
        assert result["turnResult"] is False, (label, result)
        assert result["turns"] == 0, (label, result)
        assert [row["kind"] for row in result["saves"]] == ["fraction"], (label, result)
        assert result["saves"][-1]["cfi"] == result["live"], (label, result)
        assert result["state"]["active"] is None and result["transition"]["animation"] is False, (label, result)
        interruptions[label] = {"turnResult": result["turnResult"], "seekResult": result["seekResult"],
                                "saves": result["saves"], "turns": result["turns"],
                                "live": result["live"], "locked": result["transition"]["locked"]}
    report["animation_interruption"] = interruptions
    print("running Cover and Slide turns interrupted by the latest explicit seek: no stale commit", flush=True)

    # Fast alternating turns in animated modes: every queued turn still settles
    # in order once, with the final page back at the starting page.
    bursts = {}
    for mode, label in ((1, "cover"), (2, "slide")):
        prepare(dict(rp.CFG, turnAnim=mode), warm=True)
        start = page_state(page)
        burst = page.evaluate(
            """async () => {
              const dirs = Array.from({length: 10}, (_, i) => i % 2 === 0);
              const results = await Promise.all(dirs.map(d => reader('turn', d)));
              await new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)));
              return {results, page: document.querySelector('foliate-view').renderer.page,
                cfi: document.querySelector('foliate-view').lastLocation?.cfi,
                state: readerNavState()};
            }"""
        )
        wait_nav_idle(page)
        end = page_state(page)
        assert all(burst["results"]) and len(burst["results"]) == 10, (label, burst)
        assert end["turns"] == 10 and end["saves"] == 10, (label, end)
        assert end["page"] == start["page"] and end["cfi"] == start["cfi"], (label, start, end)
        assert burst["state"]["active"] is None and burst["state"]["queuedTurns"] == 0, burst
        bursts[label] = {"results": burst["results"], "saves": end["saves"], "turns": end["turns"],
                         "page": end["page"]}
    report["animation_burst"] = bursts
    print("10 rapid alternating turns in Cover and Slide: all settle, exact round-trip", flush=True)
    return report


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--scope", action="append", default=[])
    args = parser.parse_args()
    OUT.mkdir(parents=True, exist_ok=True)
    report = {"scope": args.scope, "tests": {}}
    with sync_playwright() as pw:
        browser = pw.chromium.launch(
            channel="chrome", headless=True, args=["--disable-background-networking"]
        )
        errors = []
        if not args.scope or "onehand" in args.scope:
            touch_page, touch_context = setup_touch_page(browser)
            touch_page.on("pageerror", lambda e: errors.append(str(e)))
            report["tests"]["onehand"] = one_hand_checks(touch_page)
            touch_context.close()
        if not args.scope or "nav" in args.scope or "seek" in args.scope or "anim" in args.scope:
            nav_page = rp.setup_page(browser)
            nav_page.on("pageerror", lambda e: errors.append(str(e)))
            if not args.scope or "nav" in args.scope:
                report["tests"]["nav"] = nav_checks(nav_page)
            if not args.scope or "seek" in args.scope:
                report["tests"]["seek"] = seek_checks(nav_page)
            if not args.scope or "anim" in args.scope:
                report["tests"]["anim"] = animation_checks(nav_page)
            nav_page.context.close()
        browser.close()
    report["page_errors"] = errors
    target = OUT / ("report-" + ("all" if not args.scope else "-".join(args.scope)) + ".json")
    target.write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    assert not errors, errors
    print(json.dumps({"tests": {k: len(v) if isinstance(v, list) else (len(v) if isinstance(v, dict) else v)
                                for k, v in report["tests"].items()}}, ensure_ascii=False))
