"""Synthetic renderer performance harness for QuillLeaf page turns.

Run from the repository root with Playwright/Chrome installed:
    python tests/reader_perf.py --label baseline --out build/qa/perf-baseline.json

Only local synthetic EPUB content and mocked Siwu bridge messages are used.
The reports distinguish first visible frame, place callback, and settled turn;
rAF pacing measurements do not read styles each frame.
"""
from __future__ import annotations

import argparse
import io
import json
import os
import statistics
import zipfile
from pathlib import Path
from urllib.parse import urlparse

from playwright.sync_api import sync_playwright
from browser_fixture import data

ROOT = Path(__file__).resolve().parents[1]
ASSETS = (ROOT / "app/src/main/assets").resolve()
ORIGIN = "https://reader.invalid/"
OUT_DEFAULT = ROOT / "build/qa/perf.json"


def fixture_epub() -> bytes:
    """Short first chapters for an exact boundary, long third chapter for bursts."""
    text = "天色将明，潮水缓慢地退了下去。沿着石阶走向码头，听见远处传来第一班渡船的汽笛声。"
    buf = io.BytesIO()
    with zipfile.ZipFile(io.BytesIO(data)) as src, zipfile.ZipFile(buf, "w") as dst:
        for key in src.namelist():
            content = src.read(key)
            if key == "c0.xhtml":
                content = (
                    '<html xmlns="http://www.w3.org/1999/xhtml"><head><title>风从海上来</title>'
                    "<style>p{text-align:justify}</style></head><body><h1>风从海上来</h1>"
                    f"<p>1　{text}</p></body></html>"
                ).encode()
            elif key == "c1.xhtml":
                content = (
                    '<html xmlns="http://www.w3.org/1999/xhtml"><head><title>駅の向こう</title>'
                    "<style>p{text-align:justify}</style></head><body><h1>駅の向こう</h1>"
                    f"<p>1　{text}</p></body></html>"
                ).encode()
            elif key == "c2.xhtml":
                body = "".join(f"<p>{i + 1}　{text}</p>" for i in range(600))
                content = (
                    '<html xmlns="http://www.w3.org/1999/xhtml"><head><title>冬夜的信</title>'
                    "<style>p{text-align:justify}</style></head><body><h1>冬夜的信</h1>"
                    f"{body}</body></html>"
                ).encode()
            dst.writestr(key, content)
    return buf.getvalue()


EPUB = fixture_epub()
CFG = dict(
    ink=False, eink=False, tone=0, size=20, height=18, space=0, font=0, bold=False,
    weight=0, vertical=False, scroll=False, edge=20, topMargin=8, bottomMargin=8, zone=30,
)
SCENARIOS = [
    ("phone_default", dict(CFG)),
    ("eink_default", dict(CFG, eink=True)),
    ("phone_fast", dict(CFG, turnAnim=1)),
    ("phone_smooth", dict(CFG, turnAnim=2)),
    ("eink_smooth_request", dict(CFG, eink=True, turnAnim=2)),
]


def route(r):
    url = r.request.url
    if not url.startswith(ORIGIN):
        return r.abort()
    key = urlparse(url).path.lstrip("/")
    if key == "book.epub":
        return r.fulfill(body=EPUB, content_type="application/epub+zip")
    file = (ASSETS / key).resolve()
    if ASSETS not in file.parents or not file.is_file():
        return r.abort()
    mime = {".js": "text/javascript", ".html": "text/html; charset=utf-8", ".otf": "font/otf"}.get(
        file.suffix, "application/octet-stream"
    )
    r.fulfill(path=file, content_type=mime)


def until(page, predicate, timeout=8000):
    for _ in range(timeout // 25):
        if page.evaluate(predicate):
            return
        page.wait_for_timeout(25)
    raise AssertionError((predicate, page.evaluate("msgs.slice(-3)")))


def open_page(page, config):
    page.goto(ORIGIN + "index.html")
    until(page, "window.reader !== undefined")
    page.evaluate(
        "arg => reader('start',arg)",
        dict(config=config, location={}, bookmarks=[], session="perf"),
    )
    until(page, "msgs.some(m=>m.type==='ready')")
    page.evaluate("msgs.length=0; __posted.length=0")


def jump(page, href):
    page.evaluate("href => reader('jump',href)", href)
    target = page.evaluate("href => document.querySelector('foliate-view').resolveNavigation(href).index", href)
    until(page, f"document.querySelector('foliate-view').renderer.getContents()[0]?.index==={target}")
    page.wait_for_timeout(140)
    page.evaluate("msgs.length=0; __posted.length=0")


PAGE_HELPERS = r"""
() => {
  if (window.__perfHelpers) return;
  window.__perfHelpers = true;
  const view = () => document.querySelector('foliate-view');
  const visual = () => {
    const v = view(), r = v.renderer, c = r.getContents()[0];
    if (!c) return {section: -1, page: -1, start: 0, transform: 'none'};
    const frame = c.doc?.defaultView?.frameElement;
    return {
      section: c.index, page: r.page, start: r.start,
      transform: frame?.parentElement ? getComputedStyle(frame.parentElement).transform : 'none',
    };
  };
  const messageSlice = start => __posted.slice(start);
  window.__turn = async (forward) => {
    const v = view(), r = v.renderer, initial = visual(), msgStart = __posted.length;
    let firstVisual = null, firstSection = null, stopped = false, scrollEvents = 0;
    const onScroll = () => scrollEvents++;
    r.addEventListener('scroll', onScroll);
    const t0 = performance.now();
    const tick = t => {
      const now = visual();
      if (firstVisual === null && (now.start !== initial.start || now.page !== initial.page ||
          now.section !== initial.section || now.transform !== initial.transform)) firstVisual = t;
      if (firstSection === null && now.section !== initial.section) firstSection = t;
      if (!stopped) requestAnimationFrame(tick);
    };
    const pending = window.reader('turn', forward);
    await new Promise(resolve => setTimeout(resolve, 0));
    requestAnimationFrame(tick);
    const result = await pending;
    const settled = performance.now();
    await new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)));
    stopped = true;
    r.removeEventListener('scroll', onScroll);
    const after = visual();
    const messages = messageSlice(msgStart).map(m => ({type: m.type, value: m.value, t: m.t}));
    const savePlace = messages.find(m => m.type === 'place' && m.value?.save);
    const turned = messages.filter(m => m.type === 'turned' && m.value?.changed);
    return {
      forward, result, initial, after, t0, settled, firstVisual, firstSection,
      scrollEvents, placeAt: savePlace ? savePlace.t : null,
      turnedAt: turned.length ? turned.at(-1).t : null, turnedCount: turned.length,
      savedPlaceCount: messages.filter(m => m.type === 'place' && m.value?.save).length,
      saveCfis: messages.filter(m => m.type === 'place' && m.value?.save).map(m => m.value.cfi),
      chapterChanged: turned.some(m => m.value.chapterChanged),
      turns: turned.map(m => ({t: m.t, cfi: m.value.cfi, section: m.value.section,
                              chapterChanged: m.value.chapterChanged})),
    };
  };
  window.__idle = ms => new Promise(resolve => {
    const frames = [];
    const start = performance.now();
    const tick = t => {
      frames.push(t);
      if (t - start < ms) requestAnimationFrame(tick);
      else resolve({start, end: t, frames});
    };
    requestAnimationFrame(tick);
  });
  window.__pace = async (directions) => {
    const v = view(), r = v.renderer, msgStart = __posted.length;
    const frames = [], t0 = performance.now();
    let stopped = false, scrollEvents = 0;
    const onScroll = () => scrollEvents++;
    r.addEventListener('scroll', onScroll);
    const tick = t => { frames.push(t); if (!stopped) requestAnimationFrame(tick); };
    requestAnimationFrame(tick);
    const pending = directions.map(forward => window.reader('turn', forward));
    const result = await Promise.all(pending);
    const settled = performance.now();
    await new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)));
    stopped = true;
    r.removeEventListener('scroll', onScroll);
    const messages = messageSlice(msgStart).map(m => ({type: m.type, value: m.value, t: m.t}));
    return {
      t0, settled, frames, scrollEvents, result,
      animated: r.hasAttribute('animated'), duration: r.getAttribute('turn-duration'),
      places: messages.filter(m => m.type === 'place' && m.value?.save).map(m => ({t: m.t, value: m.value})),
      turns: messages.filter(m => m.type === 'turned' && m.value?.changed).map(m => ({t: m.t, value: m.value})),
      pages: r.page, section: r.getContents()[0]?.index,
    };
  };
}
"""


def setup_page(browser):
    page = browser.new_page(device_scale_factor=1, service_workers="block")
    page.route("**/*", route)
    page.add_init_script(
        "window.msgs=[];window.__posted=[];"
        "window.Siwu={post:s=>{const m=JSON.parse(s);msgs.push(m);__posted.push({type:m.type,value:m.value,t:performance.now()});}}"
    )
    page.add_init_script("(" + PAGE_HELPERS + ")()")
    page.set_viewport_size(dict(width=360, height=578))
    return page


def pct(xs, p):
    if not xs:
        return None
    xs = sorted(xs)
    index = min(len(xs) - 1, max(0, int((len(xs) - 1) * p + 0.999999)))
    return round(xs[index], 2)


def summarize(values, nd=2):
    if not values:
        return {"n": 0, "p50": None, "p95": None, "min": None, "max": None, "mean": None}
    return {
        "n": len(values), "p50": round(statistics.median(values), nd), "p95": pct(values, 0.95),
        "min": round(min(values), nd), "max": round(max(values), nd),
        "mean": round(statistics.mean(values), nd),
    }


def frame_stats(frames, start, end, refresh):
    selected = [t for t in frames if t >= start and t <= end]

    def intervals(xs):
        return [round(b - a, 3) for a, b in zip(xs, xs[1:])]

    def calc(xs):
        ds = intervals(xs)
        dropped = sum(max(0, round(d / refresh) - 1) for d in ds) if ds else 0
        janky = sum(1 for d in ds if d > refresh * 1.5)
        return {
            "frames": len(xs), "intervals": len(ds), "interval_ms": summarize(ds, 2) if ds else None,
            "janky_intervals": janky, "janky_pct": round(100 * janky / len(ds), 2) if ds else 0,
            "dropped_proxy": dropped,
            "dropped_pct": round(100 * dropped / max(1, len(ds) + dropped), 2),
            "max_interval_ms": round(max(ds), 2) if ds else None,
            "intervals_ms": [round(d, 2) for d in ds],
        }

    return {"full_window": calc(selected), "refresh_ms": round(refresh, 3)}


def stats_summary(items, keys):
    return {
        key: summarize([item[key] for item in items if item and isinstance(item.get(key), (int, float))])
        for key in keys
    }


def run_page_measurements(page, config, cfg_name):
    page.evaluate("msgs.length=0; __posted.length=0")
    open_page(page, config)
    jump(page, "c2.xhtml")
    # Warm up layout and the turn pipeline before measuring.
    for _ in range(2):
        page.evaluate("reader('turn', true)")
        page.wait_for_timeout(60)
    idle = page.evaluate("__idle(700)")
    idle_deltas = [b - a for a, b in zip(idle["frames"], idle["frames"][1:])]
    refresh = statistics.median(idle_deltas) if idle_deltas else 16.667
    if not 4 <= refresh <= 40:
        refresh = 16.667

    singles = []
    for forward in [True] * 12 + [False] * 12:
        r = page.evaluate("forward => __turn(forward)", forward)
        r["command_ms"] = round(r["settled"] - r["t0"], 3)
        # Chrome may timestamp the first rAF slightly before the JS command task.
        r["first_visual_ms"] = (
            round(max(0.0, r["firstVisual"] - r["t0"]), 3) if r["firstVisual"] is not None else None
        )
        r["place_ms"] = round(r["placeAt"] - r["t0"], 3) if r["placeAt"] is not None else None
        r["turned_ms"] = round(r["turnedAt"] - r["t0"], 3) if r["turnedAt"] is not None else None
        r["settled_after_visual_ms"] = (
            round(r["settled"] - r["firstVisual"], 3) if r["firstVisual"] is not None else None
        )
        assert r["turnedCount"] == 1, r
        assert r["savedPlaceCount"] == 1, r
        assert r["after"]["page"] == r["initial"]["page"] + (1 if forward else -1), r
        singles.append(r)
        page.wait_for_timeout(55)

    # Pure rAF pacing without per-frame style/layout reads.
    paces = []
    for forward in [True] * 8 + [False] * 8:
        pr = page.evaluate("forward => __pace([forward])", forward)
        assert len(pr["turns"]) == 1, pr
        assert len(pr["places"]) == 1, pr
        fs = frame_stats(pr["frames"], pr["t0"], pr["settled"] + refresh * 2, refresh)
        last_place = pr["places"][-1]["t"]
        anim = None
        if pr["animated"]:
            anim = frame_stats(pr["frames"], pr["t0"], last_place, refresh)["full_window"]
        pr["summary"] = {
            "animated": pr["animated"], "duration_attr": pr["duration"],
            "turn_ms": round(pr["settled"] - pr["t0"], 2),
            "place_ms": round(last_place - pr["t0"], 2),
            "scroll_events": pr["scrollEvents"], "full": fs["full_window"], "animation": anim,
        }
        paces.append(pr["summary"])
        page.wait_for_timeout(55)

    # Queued burst: five turns submitted before awaiting any result.
    jump(page, "c2.xhtml")
    for _ in range(2):
        page.evaluate("reader('turn', true)")
        page.wait_for_timeout(60)
    bursts = []
    for _ in range(6):
        before = page.evaluate("(()=>{const r=document.querySelector('foliate-view').renderer;return r.page})()")
        pr = page.evaluate("__pace([true,true,true,true,true])")
        after = pr["pages"]
        assert len(pr["turns"]) == 5, len(pr["turns"])
        assert len(pr["places"]) == 5, len(pr["places"])
        assert after - before == 5, (before, after)
        assert len({p["value"]["cfi"] for p in pr["places"]}) == 5, pr["places"]
        assert pr["turns"][-1]["value"]["cfi"] == pr["places"][-1]["value"]["cfi"], (pr["turns"], pr["places"])
        last_place = pr["places"][-1]["t"]
        anim = None
        if pr["animated"]:
            anim = frame_stats(pr["frames"], pr["t0"], last_place, refresh)["full_window"]
        gaps = [round(b["t"] - a["t"], 2) for a, b in zip(pr["turns"], pr["turns"][1:])]
        bursts.append({
            "total_ms": round(pr["settled"] - pr["t0"], 2),
            "first_turn_ms": round(pr["turns"][0]["t"] - pr["t0"], 2),
            "last_turn_ms": round(pr["turns"][-1]["t"] - pr["t0"], 2),
            "per_turn_avg_ms": round((pr["settled"] - pr["t0"]) / 5, 2),
            "inter_turn_gap_ms": gaps,
            "place_ms": [round(p["t"] - pr["t0"], 2) for p in pr["places"]],
            "turned_ms": [round(t["t"] - pr["t0"], 2) for t in pr["turns"]],
            "scroll_events": pr["scrollEvents"],
            "full": frame_stats(pr["frames"], pr["t0"], pr["settled"] + refresh * 2, refresh)["full_window"],
            "animation": anim, "animated": pr["animated"], "duration_attr": pr["duration"],
            "pages_advanced": after - before, "cfis_unique": True,
        })
        page.wait_for_timeout(80)

    # Exact chapter boundary: c0 has one page and c1 follows it.
    boundary = []
    for _ in range(8):
        open_page(page, config)
        before = page.evaluate("""() => {
          const v=document.querySelector('foliate-view'), r=v.renderer, c=r.getContents()[0];
          return {section:c.index,page:r.page,pages:r.pages,atStart:r.atStart,atEnd:r.atEnd};
        }""")
        assert before["section"] == 0, before
        b = page.evaluate("__turn(true)")
        assert b["turnedCount"] == 1 and b["savedPlaceCount"] == 1, b
        assert b["initial"]["section"] == 0 and b["after"]["section"] == 1, (b["initial"], b["after"])
        assert b["chapterChanged"] and b["turns"][0]["chapterChanged"], b["turns"]
        boundary.append({
            "initial_page": b["initial"]["page"], "initial_pages": before["pages"],
            "first_visual_ms": round(max(0.0, b["firstVisual"] - b["t0"]), 3),
            "first_section_visual_ms": (
                round(max(0.0, b["firstSection"] - b["t0"]), 3) if b["firstSection"] is not None else None
            ),
            "place_ms": round(b["placeAt"] - b["t0"], 3),
            "turned_ms": round(b["turnedAt"] - b["t0"], 3),
            "settled_ms": round(b["settled"] - b["t0"], 3),
            "scroll_events": b["scrollEvents"],
            "section_changed": True, "chapter_changed": True,
            "turned_count": b["turnedCount"], "saved_place_count": b["savedPlaceCount"],
        })
        page.evaluate("msgs.length=0; __posted.length=0")

    frame_keys = ("frames", "intervals", "janky_intervals", "janky_pct", "dropped_proxy", "dropped_pct", "max_interval_ms")
    pacing_anim = [p["animation"] for p in paces if p["animation"]]
    burst_anim = [b["animation"] for b in bursts if b["animation"]]
    return {
        "name": cfg_name, "config": config, "refresh_ms": round(refresh, 3),
        "idle": {
            "n": len(idle_deltas), "p50_ms": round(statistics.median(idle_deltas), 2) if idle_deltas else None,
            "p95_ms": pct(idle_deltas, 0.95), "max_ms": round(max(idle_deltas), 2) if idle_deltas else None,
        },
        "turns": {
            "count": len(singles),
            "forward": sum(1 for r in singles if r["forward"]),
            "backward": sum(1 for r in singles if not r["forward"]),
            "first_visual_ms": summarize([r["first_visual_ms"] for r in singles]),
            "place_ms": summarize([r["place_ms"] for r in singles]),
            "turned_ms": summarize([r["turned_ms"] for r in singles]),
            "settled_ms": summarize([r["command_ms"] for r in singles]),
            "settled_after_visual_ms": summarize([r["settled_after_visual_ms"] for r in singles]),
            "scroll_events": summarize([r["scrollEvents"] for r in singles]),
            "all_forward_backward_pages_once": True,
            "samples": singles,
        },
        "pacing": {
            "samples": len(paces),
            "animated": paces[0]["animated"] if paces else None,
            "duration_attr": paces[0]["duration_attr"] if paces else None,
            "turn_ms": summarize([p["turn_ms"] for p in paces]),
            "place_ms": summarize([p["place_ms"] for p in paces]),
            "scroll_events": summarize([p["scroll_events"] for p in paces]),
            "full": stats_summary([p["full"] for p in paces], frame_keys),
            "animation": stats_summary(pacing_anim, frame_keys) if pacing_anim else None,
            "raw": paces,
        },
        "burst": {
            "count": len(bursts), "turns_per_burst": 5, "new_each_burst": True,
            "total_ms": summarize([b["total_ms"] for b in bursts]),
            "first_turn_ms": summarize([b["first_turn_ms"] for b in bursts]),
            "last_turn_ms": summarize([b["last_turn_ms"] for b in bursts]),
            "per_turn_avg_ms": summarize([b["per_turn_avg_ms"] for b in bursts]),
            "inter_turn_gap_ms": [g for b in bursts for g in b["inter_turn_gap_ms"]],
            "scroll_events": summarize([b["scroll_events"] for b in bursts]),
            "full": stats_summary([b["full"] for b in bursts], frame_keys),
            "animation": stats_summary(burst_anim, frame_keys) if burst_anim else None,
            "raw": bursts,
        },
        "chapter_boundary": {
            "count": len(boundary), "section_changed": True, "chapter_changed": True,
            "first_visual_ms": summarize([b["first_visual_ms"] for b in boundary]),
            "first_section_visual_ms": summarize([b["first_section_visual_ms"] for b in boundary]),
            "place_ms": summarize([b["place_ms"] for b in boundary]),
            "turned_ms": summarize([b["turned_ms"] for b in boundary]),
            "settled_ms": summarize([b["settled_ms"] for b in boundary]),
            "scroll_events": summarize([b["scroll_events"] for b in boundary]),
            "turned_exactly_once": all(b["turned_count"] == 1 for b in boundary),
            "saved_place_exactly_once": all(b["saved_place_count"] == 1 for b in boundary),
            "raw": boundary,
        },
    }


def run_color_checks(page):
    """Colors are independent of the animation/E Ink performance axis."""
    def styles(config):
        open_page(page, config)
        return page.evaluate("""() => {
          const v=document.querySelector('foliate-view'), r=v.renderer;
          const {doc}=r.getContents()[0], s=doc.defaultView.getComputedStyle(doc.body);
          return {paper:getComputedStyle(document.body).backgroundColor, docBg:s.backgroundColor,
                  text:s.color, animated:r.hasAttribute('animated'),
                  duration:r.getAttribute('turn-duration'),
                  filters:[...doc.querySelectorAll('img,svg')].map(el=>getComputedStyle(el).filter)};
        }""")

    normal = styles(dict(CFG))
    eink = styles(dict(CFG, eink=True))
    mono = styles(dict(CFG, eink=True, ink=True, turnAnim=2))
    eink_smooth = styles(dict(CFG, eink=True, turnAnim=2))
    return {
        "normal": normal, "eink": eink, "eink_explicit_mono": mono, "eink_smooth_request": eink_smooth,
        "eink_colors_match_normal": (
            normal["paper"] == eink["paper"] and normal["docBg"] == eink["docBg"] and normal["text"] == eink["text"]
        ),
        "eink_filters_match_normal": normal["filters"] == eink["filters"],
        "eink_instant": not eink["animated"],
        "eink_smooth_request_instant": not eink_smooth["animated"],
    }


def run_cancellation_checks(page):
    """A cancelled animated boundary turn must not cross chapters or keep the lock."""
    open_page(page, dict(CFG, turnAnim=2))
    page.evaluate("msgs.length=0; __posted.length=0")
    cancelled = page.evaluate("""async () => {
      const v=document.querySelector('foliate-view'), r=v.renderer;
      const before={section:r.getContents()[0]?.index, page:r.page};
      const pending=window.reader('turn', true);
      await new Promise(resolve=>setTimeout(resolve, 40));
      r.render();
      const value=await pending;
      await new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(resolve)));
      return {
        before, value,
        after:{section:r.getContents()[0]?.index, page:r.page},
        turned:msgs.filter(m=>m.type==='turned'&&m.value.changed).length,
        savedPlaces:msgs.filter(m=>m.type==='place'&&m.value.save).length,
      };
    }""")
    assert cancelled["before"]["section"] == 0, cancelled
    assert cancelled["after"]["section"] == 0, cancelled
    assert cancelled["turned"] == 0, cancelled
    assert cancelled["savedPlaces"] == 0, cancelled
    # The lock must be released: the next animated boundary turn crosses normally.
    next_turn = page.evaluate("""async () => {
      const v=document.querySelector('foliate-view'), r=v.renderer;
      const value=await window.reader('turn', true);
      await new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(resolve)));
      return {
        value, section:r.getContents()[0]?.index,
        turned:msgs.filter(m=>m.type==='turned'&&m.value.changed).length,
      };
    }""")
    assert next_turn["section"] == 1, next_turn
    assert next_turn["turned"] == 1, next_turn
    return {"cancelled_at_boundary": cancelled, "next_boundary_turn": next_turn}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--label", default="run")
    parser.add_argument("--out", type=Path, default=OUT_DEFAULT)
    parser.add_argument("--scenario", action="append", default=[])
    args = parser.parse_args()
    reports = []
    with sync_playwright() as pw:
        browser = pw.chromium.launch(channel=os.environ.get("QUILLLEAF_BROWSER_CHANNEL", "chrome"), headless=True, args=["--disable-background-networking"])
        page = setup_page(browser)
        page_errors = []
        page.on("pageerror", lambda e: page_errors.append(str(e)))
        colors = run_color_checks(page)
        cancellation = run_cancellation_checks(page)
        for name, config in SCENARIOS:
            if args.scenario and name not in args.scenario:
                continue
            print("scenario", name, flush=True)
            report = run_page_measurements(page, config, name)
            reports.append(report)
            t = report["turns"]
            print(
                " ", name,
                "first", t["first_visual_ms"]["p50"], "place", t["place_ms"]["p50"],
                "settled", t["settled_ms"]["p50"],
                "burst5", report["burst"]["total_ms"]["p50"],
                "chapter", report["chapter_boundary"]["settled_ms"]["p50"],
                "anim", report["pacing"]["animated"], report["pacing"]["duration_attr"],
                "scrollAnimDroppedP50", (
                    report["pacing"]["animation"]["dropped_pct"]["p50"]
                    if report["pacing"]["animation"] else None
                ),
                flush=True,
            )
        browser.close()
    result = {
        "label": args.label, "fixture": "synthetic c0/c1 single-page chapters, c2 600 paragraphs",
        "viewport": "360x578", "refresh_note": "idle rAF median measured per scenario; dropped = round(interval/refresh)-1",
        "colors": colors, "cancellation": cancellation,
        "page_errors": page_errors, "reports": reports,
    }
    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding="utf-8")
    print("wrote", args.out, "bytes", args.out.stat().st_size)


if __name__ == "__main__":
    main()
