"""Static paging uses the real CFI, annotation and navigation paths."""
import reader_browser as rb
import reader_perf as rp
from playwright.sync_api import sync_playwright

with sync_playwright() as pw:
    browser = pw.chromium.launch(channel="chrome", headless=True, args=["--disable-background-networking"])
    p = rp.setup_page(browser)
    rp.open_page(p, dict(rp.CFG, fastPages=True, eink=True, turnTrace=True))
    rp.jump(p, "c0.xhtml")
    p.evaluate("""() => {
        const r = document.querySelector('foliate-view').renderer
        window.cols = []
        r.addEventListener('relocate', e => cols.push([r.page, r.pages, e.detail.reason, e.detail.index]))
    }""")
    for i, forward in enumerate([False, True, False]):
        p.evaluate("x => reader('turn', x)", dict(id=i+1, forward=forward))
    assert p.evaluate("msgs.filter(m=>m.type==='place'&&m.value.save).map(m=>m.value.section)") == [1, 0]
    assert p.evaluate("msgs.filter(m=>m.type==='turned').every(m=>m.value.chapterChanged)")
    assert p.evaluate("msgs.filter(m=>m.type==='turned').map(m=>m.value.trace.id)") == [2, 3]
    cols = p.evaluate("cols")
    assert cols and all(0 < n < total-1 for n, total, *_ in cols), cols
    print('boundary ignored; adjacent chapters both directions, no sentinel relocation',cols)
    rp.jump(p, "c2.xhtml")
    p.evaluate("""async()=>{await Promise.all(Array.from({length:10},(_,i)=>reader('turn',{id:i+4,forward:true}))) }""")
    turns = p.evaluate("msgs.filter(m=>m.type==='turned').map(m=>m.value)")
    assert [t["trace"]["id"] for t in turns] == list(range(4,14))
    assert all(t["staticPage"] and t["trace"]["range"]>=0 for t in turns)
    assert len({t['cfi'] for t in turns}) == 10
    assert p.evaluate("msgs.filter(m=>m.type==='place'&&m.value.save).map(m=>m.value.cfi)") == [t['cfi'] for t in turns]
    print('10 queued keys, 10 distinct committed pages, 10 matching saves')
    p.close()
    p = browser.new_page(device_scale_factor=1, service_workers='block')
    p.route('**/*', rb.route)
    p.add_init_script("window.msgs=[];window.Siwu={post:s=>msgs.push(JSON.parse(s))}")
    rb.cfg.update(fastPages=True, eink=True)
    rb.exercise(p)
    assert not p.evaluate("msgs.some(m=>m.type==='turnBegin')")
    p.set_viewport_size(dict(width=390,height=780))
    rb.start(p)
    point = p.evaluate("""() => {
        const v=document.querySelector('foliate-view'), d=v.renderer.getContents()[0].doc
        window.links=[]
        v.addEventListener('link', e=>links.push(e.detail.href))
        const b=d.querySelector('a[href]').getBoundingClientRect()
        const f=d.defaultView.frameElement.getBoundingClientRect()
        return [b.x+f.x+b.width/2, b.y+f.y+b.height/2]
    }""")
    p.mouse.click(*point)
    p.wait_for_timeout(300)  # deferred link focus must not return to the source
    rb.until(p, """links.length===1 && links[0].endsWith('#note') &&
        document.querySelector('foliate-view').renderer.page>1""",3000)
    assert not p.evaluate("msgs.some(m=>m.type==='turned'||m.type==='turnBegin')")
    print('footnote click follows the EPUB link without a page key or refresh')
    assert not rb.external_network
    browser.close()
