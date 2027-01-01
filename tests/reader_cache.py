"""Synthetic rc4/rc5 page-cache, parity, invalidation and repeat tests.

Run from the repository root:
    python tests/reader_cache.py            # functional checks
    python tests/reader_cache.py --bench --assets app/src/main/assets --label rc5 --out build/qa/cache-rc5.json

Only an in-memory synthetic EPUB and mocked Siwu bridge are used.
"""
import argparse
import base64
import hashlib
import io
import json
import statistics
import sys
import zipfile
from pathlib import Path
from urllib.parse import urlparse

from PIL import Image, ImageChops, ImageDraw
from playwright.sync_api import sync_playwright

ROOT = Path(__file__).resolve().parents[1]
ASSETS = (ROOT / "app/src/main/assets").resolve()
ORIGIN = "https://reader.invalid/"
TEXT = "天色将明，潮水缓慢地退了下去。沿着石阶走向码头，听见远处传来第一班渡船的汽笛声。"
CFG = dict(
    ink=False, eink=True, tone=0, size=20, height=18, space=0, font=0, bold=False, weight=0,
    vertical=False, scroll=False, edge=20, topMargin=8, bottomMargin=8, zone=30,
    turnAnim=0, fastPages=True, turnTrace=True,
)


def png(width=120, height=160):
    image = Image.new("RGB", (width, height), "#b7896f")
    draw = ImageDraw.Draw(image)
    draw.rectangle((8, 8, width - 9, height - 9), outline="#f4efe2", width=3)
    draw.line((15, height - 20, width - 16, 20), fill="#40564d", width=5)
    out = io.BytesIO()
    image.save(out, "PNG")
    return out.getvalue()


ART = png()
IMAGE_B64 = base64.b64encode(ART).decode()
PAGE_ERRORS = []


def fixture_epub():
    long_text = TEXT * 260
    chapters = [
        ("c0", "横排长段",
         '<p id="huge">' + long_text + '</p>' +
         "".join(f"<p>{i + 1}　{TEXT}</p>" for i in range(500)) +
         '<p><ruby>海辺<rt>うみべ</rt></ruby>の朝。<ruby>潮汐<rt>cháo xī</rt></ruby>将至。</p>',
         "", ""),
        ("c1", "竖排长章",
         "".join(f"<p>{i + 1}　{TEXT}</p>" for i in range(500)),
         "", "html,body {writing-mode:vertical-rl}"),
        ("c2", "右至左长章",
         "".join(f"<p>{i + 1}　{TEXT}</p>" for i in range(500)),
         ' dir="rtl"', "html,body {direction:rtl}"),
        ("c3", "插图与脚注",
         '<p><a id="note-link" href="#note">[注]</a></p>' +
         '<p id="selectable">' + TEXT * 30 + '</p>' +
         '<img id="fixed-image" src="art.png" alt="合成插图"/>' +
         "".join(f"<p>{i + 1}　{TEXT}</p>" for i in range(220)) +
         '<aside id="note" epub:type="footnote">合成脚注：仅用于缓存失效与链接导航测试。</aside>',
         "", ""),
    ]
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as z:
        z.writestr("mimetype", "application/epub+zip")
        z.writestr("META-INF/container.xml",
                   '<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container" version="1.0">'
                   '<rootfiles><rootfile full-path="content.opf" media-type="application/oebps-package+xml"/>'
                   '</rootfiles></container>')
        z.writestr("art.png", ART)
        manifest = spine = toc = ""
        for name, title, body, attrs, style in chapters:
            manifest += f'<item id="{name}" href="{name}.xhtml" media-type="application/xhtml+xml"/>'
            spine += f'<itemref idref="{name}"/>'
            toc += f'<li><a href="{name}.xhtml">{title}</a></li>'
            z.writestr(
                f"{name}.xhtml",
                f'<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops" '
                f'xml:lang="zh"{attrs}><head><title>{title}</title><style>{style} '
                f'p{{text-align:justify}} img{{margin:8px}}</style></head><body><h1>{title}</h1>{body}</body></html>',
            )
        z.writestr("nav.xhtml", '<html xmlns="http://www.w3.org/1999/xhtml"><head><title>目录</title></head>'
                   f'<body><nav epub:type="toc"><ol>{toc}</ol></nav></body></html>')
        z.writestr("content.opf", '<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="uid">'
                   '<metadata xmlns:dc="http://purl.org/dc/elements/1.1/">'
                   '<dc:identifier id="uid">urn:uuid:5fba17a5-5bdb-4ab8-a92e-3f16c5e08fa4</dc:identifier>'
                   '<dc:title>合成页缓存测试</dc:title><dc:language>zh</dc:language>'
                   '<meta property="dcterms:modified">2025-01-01T00:00:00Z</meta></metadata>'
                   '<manifest><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>'
                   f'<item id="art" href="art.png" media-type="image/png"/>{manifest}</manifest>'
                   f'<spine>{spine}</spine></package>')
    return buf.getvalue()


EPUB = fixture_epub()
EXTERNAL = []


def make_route(assets):
    assets = assets.resolve()

    def route(r):
        url = r.request.url
        if not url.startswith(ORIGIN):
            EXTERNAL.append(url)
            return r.abort()
        key = urlparse(url).path.lstrip("/")
        if key == "book.epub":
            return r.fulfill(body=EPUB, content_type="application/epub+zip")
        file = (assets / key).resolve()
        if assets not in file.parents or not file.is_file():
            return r.abort()
        mime = {".js": "text/javascript", ".html": "text/html; charset=utf-8", ".otf": "font/otf",
                ".png": "image/png"}.get(file.suffix, "application/octet-stream")
        r.fulfill(path=file, content_type=mime)
    return route


def until(page, predicate, timeout=8000):
    for _ in range(timeout // 25):
        if page.evaluate(predicate):
            return
        page.wait_for_timeout(25)
    raise AssertionError((predicate, page.evaluate("msgs.slice(-3)")))


def open_page(browser, config, location=None, assets=ASSETS):
    page = browser.new_page(viewport={"width": 360, "height": 578}, device_scale_factor=1, service_workers="block")
    page.route("**/*", make_route(assets))
    page.add_init_script(
        "window.msgs=[];window.__posted=[];"
        "window.Siwu={post:s=>{const m=JSON.parse(s);msgs.push(m);"
        "__posted.push({type:m.type,value:m.value,t:performance.now(),order:__posted.length});}}"
    )
    page.goto(ORIGIN + "index.html")
    page.on("pageerror", lambda e: PAGE_ERRORS.append(str(e)))
    until(page, "window.reader !== undefined")
    page.evaluate("arg => reader('start',arg)",
                  dict(config=config, location=location or {}, bookmarks=[], session="cache-fixture"))
    until(page, "msgs.some(m=>m.type==='ready')")
    page.evaluate("msgs.length=0; __posted.length=0")
    return page


def reset_messages(page):
    page.evaluate("msgs.length=0; __posted.length=0")


def jump(page, href, wait=0):
    page.evaluate("href => reader('jump',href)", href)
    target = page.evaluate("href => document.querySelector('foliate-view').resolveNavigation(href).index", href)
    until(page, f"document.querySelector('foliate-view').renderer.getContents()[0]?.index==={target}")
    page.wait_for_timeout(160 + wait)
    reset_messages(page)


def state(page):
    return page.evaluate("""() => {
        const v=document.querySelector('foliate-view'), r=v.renderer
        const page=msgs.filter(m=>m.type==='place').at(-1)?.value
        return {page:r.page,pages:r.pages,section:r.getContents()[0]?.index,cfi:v.lastLocation?.cfi,
                scroll:[r.getContents()[0]?.doc.defaultView.frameElement.parentElement.parentElement.scrollLeft,
                        r.getContents()[0]?.doc.defaultView.frameElement.parentElement.parentElement.scrollTop],
                fast:r.staticPages,animated:r.hasAttribute('animated'),
                turns:msgs.filter(m=>m.type==='turned'&&m.value.changed).length,
                saves:msgs.filter(m=>m.type==='place'&&m.value.save).length,
                placeCfi:page?.cfi,pageLabel:page?.page,placeBeforeTurn:(()=>{
                    let p=-1,t=-1;__posted.forEach((m,i)=>{if(m.type==='place'&&m.value?.save)p=i;
                    if(m.type==='turned'&&m.value?.changed)t=i});return p>=0&&t>p})()}
    }""")


def turn(page, forward, force_miss=False):
    reset_messages(page)
    result = page.evaluate("""async ({forward,force}) => {
        const v=document.querySelector('foliate-view'), r=v.renderer
        if(force) r.invalidatePages?.()
        const before={page:r.page,section:r.getContents()[0]?.index,cfi:v.lastLocation?.cfi}
        const t0=performance.now()
        await reader('turn', forward)
        const t1=performance.now()
        await new Promise(res=>requestAnimationFrame(()=>requestAnimationFrame(res)))
        const turned=msgs.filter(m=>m.type==='turned'&&m.value.changed).at(-1)
        const postedPlace=__posted.filter(m=>m.type==='place'&&m.value?.save).at(-1)
        const postedTurn=__posted.filter(m=>m.type==='turned'&&m.value?.changed).at(-1)
        return {before,after:{page:r.page,section:r.getContents()[0]?.index,cfi:v.lastLocation?.cfi},
            placeCfi:postedPlace?.value?.cfi,turnedCfi:postedTurn?.value?.cfi,
            trace:turned?.value.trace,
            turnMs:t1-t0,placeMs:postedPlace?.t,
            placeBeforeTurn:!!postedPlace&&!!postedTurn&&postedPlace.order<postedTurn.order,
            saves:msgs.filter(m=>m.type==='place'&&m.value.save).length,
            turns:msgs.filter(m=>m.type==='turned'&&m.value.changed).length}
    }""", {"forward": forward, "force": force_miss})
    result["shot"] = page.screenshot()
    return result


def frame(png_bytes):
    return Image.open(io.BytesIO(png_bytes)).convert("RGB")


def parity_run(browser, config, chapter, pattern, mode):
    page = open_page(browser, config)
    jump(page, chapter)
    if mode == "warm":
        page.wait_for_timeout(420)
    rows = []
    try:
        for i, forward in enumerate(pattern):
            if mode == "warm":
                page.wait_for_timeout(320)
            row = turn(page, forward, force_miss=(mode == "miss"))
            row["state"] = state(page)
            assert row["turns"] == 1 and row["saves"] == 1, row
            assert row["placeBeforeTurn"], row
            assert row["placeCfi"] == row["turnedCfi"] == row["after"]["cfi"], row
            assert row["state"]["scroll"] == [0, 0] or mode == "standard", row
            if mode == "warm":
                assert row["trace"] and row["trace"].get("cache") is True, row["trace"]
                assert row["trace"].get("cfiPrepared") is True and row["trace"].get("cfi") == 0, row["trace"]
            elif mode == "miss":
                assert row["trace"] and row["trace"].get("cache") is False, row["trace"]
                assert row["trace"].get("cfiPrepared") is True, row["trace"]
            rows.append(row)
    finally:
        page.close()
    return rows


def test_pixel_cfi_parity(browser):
    pattern = [True] * 5 + [False] * 3
    for chapter in ("c0.xhtml", "c1.xhtml", "c2.xhtml"):
        warm = parity_run(browser, CFG, chapter, pattern, "warm")
        miss = parity_run(browser, CFG, chapter, pattern, "miss")
        standard = parity_run(browser, dict(CFG, fastPages=False), chapter, pattern, "standard")
        for i, (a, b, c) in enumerate(zip(warm, miss, standard)):
            assert a["after"] == b["after"] == c["after"], (chapter, i, a["after"], b["after"], c["after"])
            assert a["placeCfi"] == b["placeCfi"] == c["placeCfi"], (chapter, i)
            assert not ImageChops.difference(frame(a["shot"]), frame(b["shot"])).getbbox(), (chapter, i, "warm-miss")
            assert not ImageChops.difference(frame(a["shot"]), frame(c["shot"])).getbbox(), (chapter, i, "warm-standard")
        print("parity", chapter, "warm/miss/standard CFI + pixels exact", flush=True)


def test_burst_reverse_order(browser):
    page = open_page(browser, CFG)
    try:
        jump(page, "c0.xhtml", 420)
        reset_messages(page)
        result = page.evaluate("""async () => {
            const v=document.querySelector('foliate-view'), r=v.renderer
            const start={page:r.page,section:r.getContents()[0]?.index}
            await Promise.all(Array.from({length:10},()=>reader('turn',true)))
            await new Promise(res=>requestAnimationFrame(()=>requestAnimationFrame(res)))
            const forward={page:r.page,turns:msgs.filter(m=>m.type==='turned'&&m.value.changed),
                saves:msgs.filter(m=>m.type==='place'&&m.value.save)}
            const forwardOrder=__posted.filter(m=>m.type==='place'&&m.value?.save||m.type==='turned'&&m.value?.changed)
                .map(m=>({type:m.type,cfi:m.value.cfi,order:m.order}))
            msgs.length=0;__posted.length=0
            await Promise.all(Array.from({length:6},()=>reader('turn',false)))
            await new Promise(res=>requestAnimationFrame(()=>requestAnimationFrame(res)))
            return {start,forward,forwardOrder,
                backward:{page:r.page,turns:msgs.filter(m=>m.type==='turned'&&m.value.changed),
                    saves:msgs.filter(m=>m.type==='place'&&m.value.save)},
                backwardOrder:__posted.filter(m=>m.type==='place'&&m.value?.save||m.type==='turned'&&m.value?.changed)
                    .map(m=>({type:m.type,cfi:m.value.cfi,order:m.order}))}
        }""")
        for direction in ("forward", "backward"):
            data = result[direction]
            assert len(data["turns"]) == len(data["saves"]) == (10 if direction == "forward" else 6), data
            order = result[direction + "Order"]
            paired = []
            for i in range(0, len(order), 2):
                assert order[i]["type"] == "place" and order[i + 1]["type"] == "turned", order
                assert order[i]["cfi"] == order[i + 1]["cfi"], order
                paired.append(order[i]["cfi"])
            assert len(set(paired)) == len(paired), paired
            assert paired == [m["value"]["cfi"] for m in data["turns"]], paired
        assert result["forward"]["page"] - result["start"]["page"] == 10, result
        assert result["backward"]["page"] == result["forward"]["page"] - 6, result
        # Reverse returns to the exact CFI of page 4 after 10 forward, then 6 back.
        assert result["backward"]["turns"][-1]["value"]["cfi"] == result["forward"]["turns"][3]["value"]["cfi"]
        assert not result["forward"]["turns"][0]["value"].get("chapterChanged")
        print("burst 10 forward + reverse 6: 16 places before 16 turned, exact CFIs, no extras", flush=True)
    finally:
        page.close()


def test_invalidation_and_navigation(browser):
    page = open_page(browser, CFG)
    try:
        jump(page, "c0.xhtml", 420)
        warm = turn(page, True)
        assert warm["trace"].get("cache") is True and warm["turns"] == 1
        cold = turn(page, True, force_miss=True)
        assert cold["trace"].get("cache") is False and cold["turns"] == 1
        # A DOM paragraph and text edits invalidate the geometry cache.
        page.evaluate("""() => {
            const doc=document.querySelector('foliate-view').renderer.getContents()[0].doc
            const p=doc.createElement('p');p.textContent='插入段落，布局必须失效。';doc.body.insertBefore(p,doc.body.firstChild)
            doc.querySelector('p').firstChild.data += '追加文字'
        }""")
        after_dom = turn(page, True)
        assert after_dom["trace"].get("generation") != cold["trace"].get("generation"), after_dom["trace"]
        assert after_dom["turns"] == 1
        page.wait_for_timeout(420)
        after_reprepare = turn(page, True)
        assert after_reprepare["trace"].get("cache") is True
        # Dynamic image load and a CSS font change both invalidate before reuse.
        page.evaluate("""async b64 => {
            const doc=document.querySelector('foliate-view').renderer.getContents()[0].doc
            const img=doc.createElement('img')
            img.src='data:image/png;base64,' + b64
            img.style.cssText='display:block;width:180px;height:120px'
            doc.body.insertBefore(img,doc.body.firstChild)
            await img.decode().catch(()=>{})
            const style=doc.createElement('style')
            style.textContent='@font-face{font-family:Late;src:url("https://reader.invalid/typefaces/QuillLeafTextSerif-Regular.otf")} p{letter-spacing:0.7px} body{line-height:1.2}'
            doc.head.append(style)
            await doc.fonts.load('16px Late','山川异域').catch(()=>{})
        }""", IMAGE_B64)
        page.wait_for_timeout(250)
        after_image = turn(page, True)
        assert after_image["trace"].get("generation") != after_reprepare["trace"].get("generation"), after_image["trace"]
        # Highlight, selection, annotation hit and footnote keep their own paths.
        page.close()
        page = open_page(browser, CFG)
        jump(page, "c3.xhtml", 420)
        page.evaluate("""() => {
            const v=document.querySelector('foliate-view'), r=v.renderer
            const {doc}=r.getContents()[0]
            window.pick=()=>{
                const visible=v.resolveNavigation(v.lastLocation.cfi).anchor(doc)
                const walker=doc.createTreeWalker(doc.body,NodeFilter.SHOW_TEXT)
                let n=null, off=0
                for(let t; t=walker.nextNode();){
                    if(!t.data.trim() || !visible.isPointInRange(t,0)) continue
                    const start=visible.startContainer===t?visible.startOffset:0
                    if(t.length-start>=120){n=t;off=start;break}
                }
                if(!n) throw Error('no visible text')
                const range=doc.createRange()
                range.setStart(n,off);range.setEnd(n,off+120)
                const sel=doc.getSelection();sel.removeAllRanges();sel.addRange(range)
            }
            window.overlayRects=()=>{
                const {overlayer}=r.getContents()[0]
                const b=overlayer.element.querySelector('rect')?.getBoundingClientRect()
                return b?[b.left+2,b.top+b.height/2]:null
            }
            window.cols=[]
            r.addEventListener('relocate',e=>cols.push([r.page,r.getContents()[0]?.index,e.detail.reason]))
        }""")
        before = state(page)
        page.evaluate("pick()")
        until(page, "msgs.at(-1)?.value?.phase==='selection'", 1800)
        selected = page.evaluate("msgs.at(-1).value")
        assert selected["href"].startswith("epubcfi(")
        page.evaluate("reader('clearSelection',true)")
        page.evaluate("href => reader('marks',[{id:'cache-mark',highlight:true,href,style:'highlight',color:1}])",
                      selected["href"])
        until(page, "window.overlayRects()!==null", 1800)
        after_mark = state(page)
        assert after_mark["page"] == before["page"] and after_mark["cfi"] == before["cfi"]
        page.mouse.click(*page.evaluate("overlayRects()"))
        assert page.evaluate("msgs.at(-1)?.value?.phase==='annotation'")
        page.evaluate("reader('clearSelection',true); reader('marks',[])")
        assert state(page)["page"] == before["page"]
        # Follow the EPUB link through the real view event.
        page.evaluate("""() => {
            const v=document.querySelector('foliate-view')
            v.renderer.getContents()[0].doc.querySelector('a[href]').dispatchEvent(new MouseEvent('click',{bubbles:true,cancelable:true}))
        }""")
        until(page, "document.querySelector('foliate-view').renderer.page>1", 2000)
        page.wait_for_timeout(180)
        note = state(page)
        assert note["turns"] == 0, note
        assert note["cfi"] != before["cfi"]
        after_note = turn(page, False)
        assert after_note["turns"] == 1 and after_note["saves"] == 1
        print("invalidation: explicit miss, DOM text/paragraph, image/font load, marks/selection/annotation/footnote", flush=True)
    finally:
        page.close()


def test_viewport_and_reopen(browser):
    page = open_page(browser, CFG)
    try:
        jump(page, "c0.xhtml", 420)
        first = turn(page, True)
        gen = first["trace"].get("generation")
        page.set_viewport_size({"width": 390, "height": 690})
        page.wait_for_timeout(850)
        resized = state(page)
        assert resized["section"] == 0 and resized["page"] >= 1
        after = turn(page, True)
        assert after["turns"] == 1 and after["saves"] == 1
        assert after["trace"].get("generation", -1) != gen, (gen, after["trace"])
        page.set_viewport_size({"width": 690, "height": 390})
        page.wait_for_timeout(850)
        rotated = turn(page, True)
        assert rotated["turns"] == 1 and rotated["saves"] == 1
        assert rotated["trace"].get("generation", -1) != after["trace"].get("generation"), rotated["trace"]
        # Zoom notification invalidates even when the layout dimensions stay unchanged.
        cdp = page.context.new_cdp_session(page)
        before_zoom = state(page)
        try:
            cdp.send("Emulation.setPageScaleFactor", {"pageScaleFactor": 1.5})
        except Exception:
            page.evaluate("window.visualViewport?.dispatchEvent(new Event('resize'))")
        page.wait_for_timeout(120)
        zoomed = state(page)
        assert zoomed["cfi"] == before_zoom["cfi"]
        zoom_turn = turn(page, True)
        assert zoom_turn["trace"].get("generation", -1) != after["trace"].get("generation"), zoom_turn["trace"]
        assert zoom_turn["trace"].get("cache") is False, zoom_turn["trace"]
        cdp.send("Emulation.setPageScaleFactor", {"pageScaleFactor": 1})
        page.wait_for_timeout(120)
        page.set_viewport_size({"width": 360, "height": 578})
        page.wait_for_timeout(850)
        restored = turn(page, True)
        assert restored["turns"] == 1 and restored["saves"] == 1
        # Save the actual last place and reopen in the same viewport at that anchor.
        place = page.evaluate("msgs.filter(m=>m.type==='place'&&m.value.save).at(-1)?.value")
        assert place and place["cfi"]
        page.close()
        page = open_page(browser, CFG, location=place)
        until(page, "document.querySelector('foliate-view').renderer.page>=1", 4000)
        reopened = state(page)
        assert reopened["cfi"] == place["cfi"], (reopened, place)
        assert not page.evaluate("msgs.some(m=>m.type==='turnSkipped')")
        again = turn(page, True)
        assert again["turns"] == 1 and again["saves"] == 1
        print("viewport + rotation + zoom generation invalidation; immediate reopen restores exact CFI", flush=True)
    finally:
        if not page.is_closed():
            page.close()


def patch_bench_page(page):
    page.evaluate("""() => {
        const v=document.querySelector('foliate-view')
        window.__prof={cfi:[]}
        const orig=v.getCFI.bind(v)
        v.getCFI=(index,range)=>{const t=performance.now();const out=orig(index,range);__prof.cfi.push(performance.now()-t);return out}
    }""")


def stats(values):
    values = sorted(x for x in values if isinstance(x, (int, float)))
    if not values:
        return {"n": 0, "p50": None, "p95": None}
    p95 = values[min(len(values) - 1, max(0, int((len(values) - 1) * .95 + .999999)))]
    return {"n": len(values), "p50": round(statistics.median(values), 2), "p95": round(p95, 2)}


def benchmark(assets, label, out, repetitions):
    with sync_playwright() as pw:
        browser = pw.chromium.launch(channel="chrome", headless=True, args=["--disable-background-networking"])
        report = {"label": label, "assets": str(assets), "chapters": {}}
        for chapter in ("c0.xhtml", "c1.xhtml", "c2.xhtml"):
            for mode in ("cold", "warm"):
                page = open_page(browser, CFG, assets=assets)
                patch_bench_page(page)
                jump(page, chapter)
                if mode == "warm":
                    page.wait_for_timeout(520)
                rows = []
                for _ in range(repetitions):
                    reset_messages(page)
                    if mode == "warm":
                        page.wait_for_timeout(420)
                    row = page.evaluate("""async ({force}) => {
                        const v=document.querySelector('foliate-view'), r=v.renderer
                        if(force) { if(r.invalidatePages) r.invalidatePages(); else r.render() }
                        const before={page:r.page,section:r.getContents()[0]?.index}
                        __prof.cfi.length=0
                        const t0=performance.now()
                        await reader('turn',true)
                        const t1=performance.now()
                        await new Promise(res=>requestAnimationFrame(()=>requestAnimationFrame(res)))
                        const turned=__posted.filter(m=>m.type==='turned'&&m.value?.changed).at(-1)
                        const place=__posted.filter(m=>m.type==='place'&&m.value?.save).at(-1)
                        return {before,after:{page:r.page,section:r.getContents()[0]?.index},
                            turnMs:t1-t0,placeMs:place?place.t-t0:null,turnedMs:turned?turned.t-t0:null,
                            trace:turned?.value?.trace??null,cfiCalls:__prof.cfi.slice(),
                            placeCfi:place?.value?.cfi,turnedCfi:turned?.value?.cfi}
                    }""", {"force": mode == "cold"})
                    rows.append(row)
                page.close()
                def values(fn):
                    return [fn(row) for row in rows if fn(row) is not None]
                traces = [row["trace"] for row in rows if row.get("trace")]
                caches = [t.get("cache") for t in traces]
                summary = {
                    "n": len(rows),
                    "hits": sum(1 for c in caches if c is True),
                    "misses": sum(1 for c in caches if c is False),
                    "no_cache_field": sum(1 for c in caches if c is None),
                    "range_G": stats(values(lambda r: (r.get("trace") or {}).get("range"))),
                    "nav_N": stats(values(lambda r: (r.get("trace") or {}).get("nav"))),
                    "prepare": stats(values(lambda r: (r.get("trace") or {}).get("prepare"))),
                    "cfi_trace": stats(values(lambda r: (r.get("trace") or {}).get("cfi"))),
                    "commit": stats(values(lambda r: (r.get("trace") or {}).get("commit"))),
                    "cfi_call_wrapper": stats([x for r in rows for x in r.get("cfiCalls", [])]),
                    "place_ms": stats(values(lambda r: r.get("placeMs"))),
                    "turn_ms": stats(values(lambda r: r.get("turnMs"))),
                }
                report["chapters"].setdefault(chapter, {})[mode] = {"summary": summary, "rows": rows}
                print(label, chapter, mode, json.dumps(summary, ensure_ascii=False), flush=True)
        browser.close()
        out.parent.mkdir(parents=True, exist_ok=True)
        out.write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
        print("wrote", out)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--bench", action="store_true")
    parser.add_argument("--functional", action="store_true")
    parser.add_argument("--assets", type=Path, default=ASSETS)
    parser.add_argument("--label", default="rc5")
    parser.add_argument("--out", type=Path, default=ROOT / "build/qa/cache.json")
    parser.add_argument("--reps", type=int, default=12)
    args = parser.parse_args()
    if args.bench:
        benchmark(args.assets, args.label, args.out, args.reps)
        return
    assert not EXTERNAL, EXTERNAL
    with sync_playwright() as pw:
        browser = pw.chromium.launch(channel="chrome", headless=True, args=["--disable-background-networking"])
        try:
            test_pixel_cfi_parity(browser)
            test_burst_reverse_order(browser)
            test_invalidation_and_navigation(browser)
            test_viewport_and_reopen(browser)
        finally:
            browser.close()
        assert not PAGE_ERRORS, PAGE_ERRORS
        assert not EXTERNAL, EXTERNAL
    print("reader_cache functional checks passed")


if __name__ == "__main__":
    main()
