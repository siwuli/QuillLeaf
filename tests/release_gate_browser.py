"""Final 1.0.0 release-gate regressions for scroll progress and navigation terminals.

Uses only the synthetic reader_perf fixture and Playwright trusted input.
"""
from __future__ import annotations

import json

from playwright.sync_api import sync_playwright

import reader_perf as rp
import reader_reliability as rr

OUT = rp.ROOT / "build/release-gate"


def state(page):
    return page.evaluate(
        """() => {
          const v = document.querySelector('foliate-view'), r = v.renderer;
          const doc = r.getContents()[0]?.doc, frame = doc?.defaultView?.frameElement?.getBoundingClientRect();
          let topEl = null;
          if (doc && frame) for (const y of [80, 120, 160, 220, 300]) {
            topEl = doc.elementFromPoint(innerWidth / 2 - frame.left, y - frame.top)?.closest?.('p,h1,h2,h3');
            if (topEl?.textContent?.trim()) break;
          }
          const saves = msgs.filter(m => m.type === 'place' && m.value.save);
          return {
            live: v.lastLocation?.cfi, section: r.getContents()[0]?.index, page: r.page,
            start: r.start, viewSize: r.viewSize, fraction: v.lastLocation?.fraction,
            visible_text: v.lastLocation?.range?.toString().slice(0, 80) ?? "",
            top_text: topEl?.textContent?.slice(0, 30) ?? "",
            saves: saves.map(m => m.value),
            turns: msgs.filter(m => m.type === 'turned' && m.value.changed).length,
            navResults: msgs.filter(m => m.type === 'navResult').map(m => m.value),
            recovered: msgs.filter(m => m.type === 'recovered').length,
            fatal: msgs.some(m => m.type === 'navFatal'),
            nav: readerNavState(),
          };
        }"""
    )


def clear(page):
    page.evaluate("msgs.length = 0; __posted.length = 0")


def touch_swipe(context, page):
    client = context.new_cdp_session(page)
    client.send("Input.dispatchTouchEvent", {
        "type": "touchStart", "touchPoints": [{"x": 180, "y": 430, "id": 1}]})
    for y in (390, 330, 260, 190, 130):
        client.send("Input.dispatchTouchEvent", {
            "type": "touchMove", "touchPoints": [{"x": 180, "y": y, "id": 1}]})
        page.wait_for_timeout(25)
    client.send("Input.dispatchTouchEvent", {"type": "touchEnd", "touchPoints": []})
    client.detach()


def open_with_location(page, config, cfi, percentage):
    page.goto(rp.ORIGIN + "index.html")
    rp.until(page, "window.reader !== undefined")
    page.evaluate(
        "arg => reader('start',arg)",
        dict(config=config, location={"cfi": cfi, "percentage": percentage},
             bookmarks=[], session="release-gate"),
    )
    rp.until(page, "msgs.some(m => m.type === 'ready')")
    page.wait_for_timeout(100)


def scroll_checks(touch_page, context):
    """A trusted touch/wheel free scroll persists one settled visible CFI."""
    report = {}
    config = dict(rp.CFG, scroll=True, turnAnim=2)
    rp.open_page(touch_page, config)
    rp.jump(touch_page, "c2.xhtml")
    clear(touch_page)
    before = state(touch_page)
    touch_swipe(context, touch_page)
    touch_page.wait_for_function(
        "() => msgs.some(m => m.type === 'place' && m.value.save) && !readerNavState().active && "
        "!readerNavState().pendingScroll", timeout=5000)
    after_touch = state(touch_page)
    assert after_touch["start"] > before["start"], (before, after_touch)
    assert len(after_touch["saves"]) == 1 and after_touch["turns"] == 0, after_touch
    assert after_touch["saves"][0]["navKind"] == "scroll", after_touch["saves"]
    assert after_touch["saves"][0]["cfi"] == after_touch["live"], after_touch
    assert after_touch["nav"]["active"] is None and not after_touch["nav"]["fatal"], after_touch["nav"]
    print("trusted touch free scroll: one save, exact visible CFI, zero turns", flush=True)
    saved = after_touch["saves"][0]
    saved_fraction = after_touch["fraction"]
    saved_text = after_touch["visible_text"]
    saved_top = after_touch["top_text"]
    saved_section = after_touch["section"]

    # Immediate close after the save and reopen at the identical CFI. Restore
    # itself must not emit another saving place.
    browser = context.browser
    touch_page.close()
    context.close()
    reopened, reopened_context = rr.setup_touch_page(browser)
    open_with_location(reopened, config, saved["cfi"], (saved_fraction or 0) * 100)
    clear(reopened)
    reopened.wait_for_timeout(900)
    restored = state(reopened)
    assert restored["section"] == saved_section, (saved, restored)
    assert saved_top and restored["top_text"] == saved_top, (saved_top, restored["top_text"])
    assert abs((restored["fraction"] or 0) - (saved_fraction or 0)) < 0.002, (saved, restored)
    assert len(restored["saves"]) == 0 and restored["turns"] == 0, restored
    print("close/reopen restored the same visible scroll text without a passive save", flush=True)
    report["touch_resume"] = {"cfi": saved["cfi"], "section": restored["section"],
                              "cfi_reopened": restored["live"],
                              "top_text_same": restored["top_text"] == saved_top,
                              "saves_after_restore": len(restored["saves"])}

    # Programmatic scroll, explicit seek, reflow and selection relocations are
    # not free-scroll saves. Each starts from a clean message window.
    clear(reopened)
    reopened.evaluate("() => { const r = document.querySelector('foliate-view').renderer; r.scrollBy(0, 800); }")
    reopened.wait_for_timeout(1000)
    programmatic = state(reopened)
    assert len(programmatic["saves"]) == 0, programmatic
    seek = reopened.evaluate(
        "async () => { const result = await reader('fraction', {fraction: 0.5, id: 301}); "
        "await new Promise(r => setTimeout(r, 800)); return result; }")
    seek_state = state(reopened)
    assert seek is True and len(seek_state["saves"]) == 1, seek_state
    assert seek_state["saves"][0]["navKind"] == "fraction", seek_state["saves"]
    assert seek_state["turns"] == 0, seek_state
    clear(reopened)
    reopened.evaluate(
        "arg => reader('config', arg)", dict(config, size=22))
    reopened.wait_for_timeout(1200)
    reflow = state(reopened)
    assert len(reflow["saves"]) == 0, reflow
    clear(reopened)
    reopened.evaluate(
        """() => { const doc = document.querySelector('foliate-view').renderer.getContents()[0].doc;
          const ps = [...doc.querySelectorAll('p')].filter(p => p.firstChild?.nodeType === 3);
          const fr = doc.defaultView.frameElement.getBoundingClientRect();
          const p = ps.find(p => { const r = p.getBoundingClientRect();
            const x = fr.left + r.left, y = fr.top + r.top;
            return r.width > 0 && x >= 1 && x < innerWidth - 1 && y >= 40 && y < innerHeight - 80; }) || ps[0];
          const range = doc.createRange();
          range.setStart(p.firstChild, 0); range.setEnd(p.firstChild, Math.min(8, p.firstChild.textContent.length));
          const sel = doc.getSelection(); sel.removeAllRanges(); sel.addRange(range); }""")
    reopened.wait_for_timeout(180)
    selected = reopened.evaluate(
        "() => { const doc=document.querySelector('foliate-view').renderer.getContents()[0].doc;"
        " return {collapsed: doc.getSelection().isCollapsed, text: doc.getSelection().toString().slice(0,10)}; }")
    assert not selected["collapsed"], selected
    clear(reopened)
    reopened.mouse.move(180, 300)
    reopened.mouse.wheel(0, 600)
    reopened.wait_for_timeout(1000)
    while_selected = state(reopened)
    assert len(while_selected["saves"]) == 0, while_selected
    reopened.evaluate("reader('clearSelection', true)")
    reopened.wait_for_timeout(150)
    clear(reopened)
    reopened.mouse.move(180, 300)
    reopened.mouse.wheel(0, 600)
    reopened.wait_for_function(
        "() => msgs.some(m => m.type === 'place' && m.value.save)", timeout=5000)
    after_clear = state(reopened)
    assert len(after_clear["saves"]) == 1 and after_clear["turns"] == 0, after_clear
    assert after_clear["saves"][0]["navKind"] == "scroll", after_clear["saves"]
    print("programmatic/seek/reflow/selection produce no free-scroll save; wheel resumes", flush=True)
    report["exclusions"] = {
        "programmatic_saves": len(programmatic["saves"]),
        "seek_saves": len(seek_state["saves"]),
        "reflow_saves": len(reflow["saves"]),
        "selection_saves": len(while_selected["saves"]),
        "wheel_after_clear_saves": len(after_clear["saves"]),
    }

    # Coalesce rapid wheel events into one settled commit, then a second
    # gesture commits a new CFI exactly once.
    clear(reopened)
    reopened.mouse.move(180, 300)
    for delta in (500, 500, 500):
        reopened.mouse.wheel(0, delta)
        reopened.wait_for_timeout(80)
    reopened.wait_for_timeout(1200)
    coalesced = state(reopened)
    assert len(coalesced["saves"]) == 1 and coalesced["turns"] == 0, coalesced
    assert coalesced["saves"][0]["cfi"] == coalesced["live"], coalesced
    first_cfi = coalesced["saves"][0]["cfi"]
    clear(reopened)
    reopened.mouse.wheel(0, 500)
    reopened.wait_for_timeout(1200)
    repeated = state(reopened)
    assert len(repeated["saves"]) == 1 and repeated["turns"] == 0, repeated
    assert repeated["saves"][0]["cfi"] != first_cfi, (first_cfi, repeated)
    report["coalesced_wheel"] = {
        "first_saves": len(coalesced["saves"]), "second_saves": len(repeated["saves"]),
        "first_cfi": first_cfi, "second_cfi": repeated["saves"][0]["cfi"],
    }
    reopened_context.close()
    print("rapid wheel events coalesce to one save; repeated gesture saves once more", flush=True)
    return report


def nav_checks(page):
    """Every request ID gets exactly one terminal result, with real rollback."""
    report = {}
    config = dict(rp.CFG, turnAnim=0)

    # Timeout with an explicit native-facing request ID, then a successful seek.
    rp.open_page(page, config)
    rp.jump(page, "c2.xhtml")
    timeout = page.evaluate(
        """async () => {
          const v = document.querySelector('foliate-view');
          const original = v.goTo.bind(v); let first = true;
          v.goTo = function(...a) { if (first) { first = false; return new Promise(() => {}); } return original(...a); };
          msgs.length = 0; __posted.length = 0;
          const before = {cfi: v.lastLocation?.cfi, page: v.renderer.page};
          const started = performance.now();
          const result = await reader('fraction', {fraction: 0.8, id: 101});
          const elapsed = performance.now() - started;
          await new Promise(r => setTimeout(r, 120));
          const failed = {cfi: v.lastLocation?.cfi, saves: msgs.filter(m => m.type === 'place' && m.value.save).length,
            results: msgs.filter(m => m.type === 'navResult').map(m => m.value), nav: readerNavState()};
          msgs.length = 0; __posted.length = 0;
          const next = await reader('fraction', {fraction: 0.4, id: 102});
          await new Promise(r => setTimeout(r, 80));
          return {before, result, elapsed, failed, next, nextR: v.lastLocation?.cfi,
            saves: msgs.filter(m => m.type === 'place' && m.value.save).length,
            results: msgs.filter(m => m.type === 'navResult').map(m => m.value)};
        }"""
    )
    assert timeout["result"] is False and timeout["failed"]["saves"] == 0, timeout
    assert timeout["failed"]["cfi"] == timeout["before"]["cfi"], timeout
    assert timeout["failed"]["results"] == [
        {"id": 101, "ok": False, "kind": "fraction", "reason": "timeout"}], timeout
    assert timeout["failed"]["nav"]["active"] is None and not timeout["failed"]["nav"]["fatal"], timeout
    assert timeout["next"] is True and len(timeout["results"]) == 1, timeout
    assert timeout["results"][0]["id"] == 102 and timeout["results"][0]["ok"] is True, timeout
    assert timeout["results"][0]["cfi"] == timeout["nextR"], timeout
    print("seek timeout: one terminal id=101 result, state restored, next id=102 succeeds", flush=True)
    report["timeout_id"] = {"elapsed_ms": round(timeout["elapsed"], 1),
                            "terminal": timeout["failed"]["results"], "retry": timeout["next"]}

    # Genuine goTo movement followed by undefined must roll back the visible page.
    moved_undefined = page.evaluate(
        """async () => {
          const v = document.querySelector('foliate-view');
          const original = v.goTo.bind(v); let first = true;
          v.goTo = async function(...a) {
            const out = await original(...a);
            if (first) { first = false; return undefined; }
            return out;
          };
          msgs.length = 0; __posted.length = 0;
          const before = {cfi: v.lastLocation?.cfi, page: v.renderer.page};
          const result = await reader('fraction', {fraction: 0.85, id: 103});
          await new Promise(r => setTimeout(r, 120));
          return {before, result, cfi: v.lastLocation?.cfi, page: v.renderer.page,
            saves: msgs.filter(m => m.type === 'place' && m.value.save).length,
            results: msgs.filter(m => m.type === 'navResult').map(m => m.value),
            nav: readerNavState()};
        }"""
    )
    assert moved_undefined["result"] is False, moved_undefined
    assert moved_undefined["cfi"] == moved_undefined["before"]["cfi"], moved_undefined
    assert moved_undefined["page"] == moved_undefined["before"]["page"], moved_undefined
    assert moved_undefined["saves"] == 0 and moved_undefined["results"] == [
        {"id": 103, "ok": False, "kind": "fraction", "reason": "failed"}], moved_undefined
    assert moved_undefined["nav"]["active"] is None and not moved_undefined["nav"]["fatal"], moved_undefined
    print("goTo moved then returned undefined: visible CFI rolled back, no save", flush=True)
    report["moved_undefined"] = {"restored": moved_undefined["cfi"] == moved_undefined["before"]["cfi"],
                                 "terminal": moved_undefined["results"]}

    # Genuine movement then error recovers, reports one error terminal, and works again.
    moved_error = page.evaluate(
        """async () => {
          const v = document.querySelector('foliate-view');
          const original = v.goTo.bind(v); let first = true;
          v.goTo = async function(...a) {
            const out = await original(...a);
            if (first) { first = false; throw new Error('injected after movement'); }
            return out;
          };
          msgs.length = 0; __posted.length = 0;
          const before = {cfi: v.lastLocation?.cfi, page: v.renderer.page};
          const result = await reader('fraction', {fraction: 0.85, id: 105});
          await new Promise(r => setTimeout(r, 120));
          const failed = {cfi: v.lastLocation?.cfi, page: v.renderer.page,
            saves: msgs.filter(m => m.type === 'place' && m.value.save).length,
            results: msgs.filter(m => m.type === 'navResult').map(m => m.value),
            recovered: msgs.filter(m => m.type === 'recovered').length, nav: readerNavState()};
          msgs.length = 0; __posted.length = 0;
          const next = await reader('turn', true);
          await new Promise(r => setTimeout(r, 100));
          return {before, result, failed, next, page: v.renderer.page,
            saves: msgs.filter(m => m.type === 'place' && m.value.save).length,
            turns: msgs.filter(m => m.type === 'turned' && m.value.changed).length};
        }"""
    )
    assert moved_error["result"] is False and moved_error["failed"]["cfi"] == moved_error["before"]["cfi"], moved_error
    assert moved_error["failed"]["page"] == moved_error["before"]["page"], moved_error
    assert moved_error["failed"]["saves"] == 0 and moved_error["failed"]["results"] == [
        {"id": 105, "ok": False, "kind": "fraction", "reason": "error"}], moved_error
    assert moved_error["failed"]["recovered"] == 1, moved_error
    assert moved_error["next"] is True and moved_error["page"] == moved_error["before"]["page"] + 1, moved_error
    assert moved_error["saves"] == moved_error["turns"] == 1, moved_error
    print("goTo moved then threw: recovered to saved CFI, one error result, next turn works", flush=True)
    report["moved_error"] = {"terminal": moved_error["failed"]["results"],
                             "next_turn": moved_error["next"]}

    # Active + pending supersession: stale ids terminate once, the newest wins.
    superseded = page.evaluate(
        """async () => {
          const v = document.querySelector('foliate-view');
          const original = v.goTo.bind(v); let first = true;
          v.goTo = async function(...a) {
            const out = await original(...a);
            if (first) { first = false; await new Promise(r => setTimeout(r, 650)); }
            return out;
          };
          msgs.length = 0; __posted.length = 0;
          const before = {cfi: v.lastLocation?.cfi, page: v.renderer.page};
          const p1 = reader('fraction', {fraction: 0.85, id: 107});
          await new Promise(r => setTimeout(r, 40));
          const p2 = reader('fraction', {fraction: 0.6, id: 108});
          await new Promise(r => setTimeout(r, 5));
          const p3 = reader('fraction', {fraction: 0.25, id: 109});
          const results = await Promise.all([p1, p2, p3]);
          await new Promise(r => setTimeout(r, 150));
          return {before, results, cfi: v.lastLocation?.cfi,
            saves: msgs.filter(m => m.type === 'place' && m.value.save).map(m => m.value),
            resultsById: msgs.filter(m => m.type === 'navResult').map(m => m.value),
            nav: readerNavState()};
        }"""
    )
    assert superseded["results"] == [False, False, True], superseded
    by_id = {}
    for item in superseded["resultsById"]:
        by_id.setdefault(item["id"], []).append(item)
    assert all(len(by_id.get(i, [])) == 1 for i in (107, 108, 109)), superseded
    assert by_id[107][0]["reason"] == "superseded" and by_id[108][0]["reason"] == "superseded", by_id
    assert by_id[109][0]["ok"] is True, by_id
    assert len(superseded["saves"]) == 1 and superseded["saves"][0]["navKind"] == "fraction", superseded
    assert superseded["saves"][0]["navId"] == 109, superseded
    assert superseded["cfi"] == superseded["saves"][0]["cfi"], superseded
    assert superseded["nav"]["active"] is None and not superseded["nav"]["fatal"], superseded
    print("active+pending supersession: each id exactly once, only newest save", flush=True)
    report["superseded"] = {"ids": {str(k): v for k, v in by_id.items()},
                            "saves": len(superseded["saves"])}

    # A panel barrier during a genuine page turn rolls back the uncommitted page.
    panel = page.evaluate(
        """async () => {
          const v = document.querySelector('foliate-view');
          const original = v.next.bind(v); let first = true;
          v.next = async function(...a) {
            const out = await original(...a);
            if (first) { first = false; await new Promise(r => setTimeout(r, 280)); }
            return out;
          };
          msgs.length = 0; __posted.length = 0;
          const before = {cfi: v.lastLocation?.cfi, page: v.renderer.page};
          const pending = reader('turn', true);
          await new Promise(r => setTimeout(r, 35));
          await reader('panel', true);
          const result = await pending;
          await new Promise(r => setTimeout(r, 100));
          const after = {cfi: v.lastLocation?.cfi, page: v.renderer.page,
            saves: msgs.filter(m => m.type === 'place' && m.value.save).length,
            turns: msgs.filter(m => m.type === 'turned' && m.value.changed).length,
            nav: readerNavState()};
          await reader('panel', false);
          await new Promise(r => setTimeout(r, 80));
          msgs.length = 0; __posted.length = 0;
          const next = await reader('turn', true);
          await new Promise(r => setTimeout(r, 100));
          return {before, result, after, next, page: v.renderer.page,
            saves: msgs.filter(m => m.type === 'place' && m.value.save).length,
            turns: msgs.filter(m => m.type === 'turned' && m.value.changed).length};
        }"""
    )
    assert panel["result"] is False and panel["next"] is True, panel
    assert panel["after"]["cfi"] == panel["before"]["cfi"] and panel["after"]["page"] == panel["before"]["page"], panel
    assert panel["after"]["saves"] == panel["after"]["turns"] == 0, panel
    assert panel["page"] == panel["before"]["page"] + 1 and panel["saves"] == panel["turns"] == 1, panel
    print("panel opened during turn: uncommitted page rolled back, later turn succeeds", flush=True)
    report["panel_stale_turn"] = {"rolled_back": panel["after"]["cfi"] == panel["before"]["cfi"],
                                  "next_turn": panel["next"]}

    # A native selection lock during a turn also cannot leave a stale page shown.
    selection = page.evaluate(
        """async () => {
          const v = document.querySelector('foliate-view');
          const original = v.next.bind(v); let first = true;
          v.next = async function(...a) {
            const out = await original(...a);
            if (first) { first = false; await new Promise(r => setTimeout(r, 420)); }
            return out;
          };
          msgs.length = 0; __posted.length = 0;
          const before = {cfi: v.lastLocation?.cfi, page: v.renderer.page};
          const pending = reader('turn', true);
          await new Promise(r => setTimeout(r, 45));
          const doc = v.renderer.getContents()[0].doc;
          const ps = [...doc.querySelectorAll('p')].filter(p => p.firstChild?.nodeType === 3);
          const fr = doc.defaultView.frameElement.getBoundingClientRect();
          const p = ps.find(p => { const r = p.getBoundingClientRect();
            const x = fr.left + r.left, y = fr.top + r.top;
            return r.width > 0 && x >= 1 && x < innerWidth - 1 && y >= 40 && y < innerHeight - 80; }) || ps[0];
          const range = doc.createRange();
          range.setStart(p.firstChild, 0); range.setEnd(p.firstChild, Math.min(8, p.firstChild.textContent.length));
          const sel = doc.getSelection(); sel.removeAllRanges(); sel.addRange(range);
          await new Promise(r => setTimeout(r, 170));
          const result = await pending;
          await new Promise(r => setTimeout(r, 120));
          const after = {cfi: v.lastLocation?.cfi, page: v.renderer.page,
            saves: msgs.filter(m => m.type === 'place' && m.value.save).length,
            turns: msgs.filter(m => m.type === 'turned' && m.value.changed).length,
            nav: readerNavState()};
          await reader('clearSelection', true);
          await new Promise(r => setTimeout(r, 100));
          msgs.length = 0; __posted.length = 0;
          const next = await reader('turn', true);
          await new Promise(r => setTimeout(r, 100));
          return {before, result, after, next, page: v.renderer.page,
            saves: msgs.filter(m => m.type === 'place' && m.value.save).length,
            turns: msgs.filter(m => m.type === 'turned' && m.value.changed).length};
        }"""
    )
    assert selection["result"] is False and selection["next"] is True, selection
    assert selection["after"]["cfi"] == selection["before"]["cfi"], selection
    assert selection["after"]["page"] == selection["before"]["page"], selection
    assert selection["after"]["saves"] == selection["after"]["turns"] == 0, selection
    assert selection["page"] == selection["before"]["page"] + 1 and selection["saves"] == selection["turns"] == 1, selection
    print("selection during turn: uncommitted page rolled back, later turn succeeds", flush=True)
    report["selection_stale_turn"] = {"rolled_back": selection["after"]["cfi"] == selection["before"]["cfi"],
                                      "next_turn": selection["next"]}

    # Recovery failure reports a fatal terminal for the waiting request ID.
    rp.open_page(page, config)
    rp.jump(page, "c2.xhtml")
    fatal = page.evaluate(
        """async () => {
          const v = document.querySelector('foliate-view');
          v.goTo = function() { return new Promise(() => {}); };
          v.open = function() { return Promise.reject(new Error('injected reopen failure')); };
          msgs.length = 0; __posted.length = 0;
          const result = await reader('fraction', {fraction: 0.5, id: 112});
          await new Promise(r => setTimeout(r, 80));
          return {result, results: msgs.filter(m => m.type === 'navResult').map(m => m.value),
            saves: msgs.filter(m => m.type === 'place' && m.value.save).length,
            fatal: msgs.some(m => m.type === 'navFatal'), nav: readerNavState()};
        }"""
    )
    assert fatal["result"] is False and fatal["fatal"] is True, fatal
    assert fatal["saves"] == 0 and fatal["results"] == [
        {"id": 112, "ok": False, "kind": "fraction", "reason": "fatal"}], fatal
    assert fatal["nav"]["fatal"] is True and fatal["nav"]["active"] is None, fatal
    print("failed recovery: waiting id=112 receives one fatal terminal", flush=True)
    report["fatal_terminal"] = {"terminal": fatal["results"]}
    return report


def animation_and_static_turn_checks(page):
    """No secondary renderer for static/none; Cover reuses one bounded ghost."""
    report = {}
    no_ghost = {}
    for label, config, turns in (
        ("static_requested_cover", dict(rp.CFG, fastPages=True, turnAnim=1), 6),
        ("none", dict(rp.CFG, turnAnim=0), 8),
    ):
        rp.open_page(page, config)
        for _ in range(turns):
            page.evaluate("async () => { await reader('turn', true); await reader('turn', false); }")
        now = page.evaluate(
            """() => {
              const v = document.querySelector('foliate-view');
              return {transition: v.renderer.transitionState(), turns: msgs.filter(
                m => m.type === 'turned' && m.value.changed).length};
            }"""
        )
        assert now["transition"]["ghost"] is False and now["transition"]["ghostDisplay"] == "none", (label, now)
        assert now["transition"]["animated"] is False, (label, now)
        no_ghost[label] = {"ghost": now["transition"]["ghost"], "ghostDisplay": now["transition"]["ghostDisplay"]}
    report["no_ghost"] = no_ghost
    print("static fast-pages and no-animation modes never allocate the secondary renderer", flush=True)

    rp.open_page(page, dict(rp.CFG, turnAnim=1))
    rp.jump(page, "c2.xhtml")
    page.evaluate("async () => { await reader('turn', true); await reader('turn', false); }")
    start_mem = page.evaluate("() => performance.memory?.usedJSHeapSize ?? null")
    for _ in range(20):
        page.evaluate("async () => { await reader('turn', true); await reader('turn', false); }")
    page.wait_for_timeout(120)
    cover = page.evaluate(
        """() => {
          const v = document.querySelector('foliate-view');
          return {transition: v.renderer.transitionState(),
            mem: performance.memory?.usedJSHeapSize ?? null,
            live: v.lastLocation?.cfi, nav: readerNavState()};
        }"""
    )
    assert cover["transition"]["ghost"] is True and cover["transition"]["ghostDisplay"] == "none", cover
    assert cover["transition"]["animation"] is False and cover["transition"]["locked"] is False, cover
    assert cover["nav"]["active"] is None and not cover["nav"]["fatal"], cover
    if start_mem and cover["mem"]:
        assert cover["mem"] < start_mem + 48 * 1024 * 1024, (start_mem, cover["mem"])
    # Leaving Cover/static mode destroys the cached secondary renderer.
    page.evaluate("arg => reader('config', arg)", dict(rp.CFG, fastPages=True, turnAnim=1))
    page.wait_for_timeout(450)
    destroyed = page.evaluate("() => document.querySelector('foliate-view').renderer.transitionState()")
    assert destroyed["ghost"] is False and destroyed["ghostDisplay"] == "none", destroyed
    report["cover_reuse"] = {
        "heap_before": start_mem, "heap_after": cover["mem"],
        "ghost_after_40_turns": True, "ghost_destroyed_on_static": True,
    }
    print("Cover reused one secondary renderer over 40 turns; static switch destroyed it", flush=True)

    # A static turn is saved before the next task after its visible frame; a
    # close/reopen at that moment lands on the exact new CFI, not the old one.
    static_cfg = dict(rp.CFG, fastPages=True, turnAnim=0)
    rp.open_page(page, static_cfg)
    rp.jump(page, "c2.xhtml")
    immediate = page.evaluate(
        """() => new Promise(resolve => {
          const v = document.querySelector('foliate-view');
          msgs.length = 0; __posted.length = 0;
          const before = {cfi: v.lastLocation?.cfi, page: v.renderer.page};
          reader('turn', true);
          const finish = () => requestAnimationFrame(() => setTimeout(() => {
            const saves = msgs.filter(m => m.type === 'place' && m.value.save);
            resolve({before, save: saves.at(-1)?.value, saves: saves.length,
              live: v.lastLocation?.cfi, page: v.renderer.page,
              turns: msgs.filter(m => m.type === 'turned' && m.value.changed).length});
          }, 0));
          const begin = performance.now();
          const waitPage = () => {
            if (v.renderer.page !== before.page) return finish();
            if (performance.now() - begin < 2500) requestAnimationFrame(waitPage);
            else resolve({before, save: null, saves: 0, live: v.lastLocation?.cfi,
              page: v.renderer.page, turns: 0, timeout: true});
          };
          requestAnimationFrame(waitPage);
        })"""
    )
    assert immediate["saves"] == immediate["turns"] == 1, immediate
    assert immediate["save"]["cfi"] == immediate["live"], immediate
    assert immediate["page"] == immediate["before"]["page"] + 1, immediate
    saved = immediate["save"]
    browser = page.context.browser
    page.close()
    reopened = rp.setup_page(browser)
    open_with_location(reopened, static_cfg, saved["cfi"], saved.get("percentage", 0))
    clear(reopened)
    reopened.wait_for_timeout(500)
    restored = state(reopened)
    assert restored["live"] == saved["cfi"] and restored["turns"] == 0, (saved, restored)
    report["static_immediate"] = {"saved_cfi": saved["cfi"], "reopened_exact": restored["live"] == saved["cfi"]}
    reopened.context.close()
    print("static new page persisted before close after its visible frame; reopen exact", flush=True)
    return report


if __name__ == "__main__":
    OUT.mkdir(parents=True, exist_ok=True)
    report = {}
    errors = []
    with sync_playwright() as pw:
        browser = pw.chromium.launch(
            channel="chrome", headless=True, args=["--disable-background-networking"])
        page, context = rr.setup_touch_page(browser)
        page.on("pageerror", lambda e: errors.append(str(e)))
        report["scroll"] = scroll_checks(page, context)
        nav_page = rp.setup_page(browser)
        nav_page.on("pageerror", lambda e: errors.append(str(e)))
        report["nav"] = nav_checks(nav_page)
        nav_page.context.close()
        anim_page = rp.setup_page(browser)
        anim_page.on("pageerror", lambda e: errors.append(str(e)))
        report["animation_memory"] = animation_and_static_turn_checks(anim_page)
        browser.close()
    report["page_errors"] = errors
    (OUT / "browser.json").write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    assert not errors, errors
    print(json.dumps({"release_gate": "PASS"}, ensure_ascii=False), flush=True)
