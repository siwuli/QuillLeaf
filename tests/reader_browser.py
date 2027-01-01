"""Offline Chromium harness. Run at project root. Only synthetic resources exist."""
import json, io, os, zipfile
from pathlib import Path
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright
from browser_fixture import data

assets = Path("app/src/main/assets").resolve()
out = Path("build/core-qa")
out.mkdir(exist_ok=True, parents=True)
origin = "https://reader.invalid/"
external_attempts = []
external_network = []
# Include the original CJK / ruby / note fixture and a separate continuous prose chapter.
buf = io.BytesIO()
with zipfile.ZipFile(io.BytesIO(data)) as src, zipfile.ZipFile(buf, 'w') as dst:
    for key in src.namelist():
        content = src.read(key)
        if key == 'c0.xhtml':
            text = content.decode()
            body = '<p>' + ('风吹过海岸，听见远处传来的汽笛声。天空微亮，沿着石阶走向码头。' * 160) + '</p>'
            content = text[:text.index('<p>1')] + body + text[text.index('<aside'):]
        if key == 'c2.xhtml':
            text = content.decode()
            probe = ('<link rel="stylesheet" href="https://evil.invalid/probe.css"/>'
                     '<img src="https://evil.invalid/probe.png" alt="" style="display:none"/>'
                     '<script>window.top.__externalScript = true</script>')
            content = text.replace('</body>', probe + '</body>').encode()
        dst.writestr(key, content)

def route(r):
    url = r.request.url
    if not url.startswith(origin):
        external_network.append(url)
        return r.abort()
    key = urlparse(url).path.lstrip('/')
    if key == 'book.epub': return r.fulfill(body=buf.getvalue(),content_type='application/epub+zip')
    file = (assets/key).resolve()
    if assets not in file.parents or not file.is_file(): return r.abort()
    r.fulfill(path=file, content_type={'.js':'text/javascript','.html':'text/html; charset=utf-8','.otf':'font/otf'}.get(file.suffix,'application/octet-stream'))

cfg = dict(ink=False,eink=False,tone=0,size=20,height=18,space=0,font=0,bold=False,weight=0,
           vertical=False,scroll=False,edge=20,topMargin=8,bottomMargin=8,zone=30,turnAnim=0)
def until(page,predicate,timeout):
    for _ in range(timeout//40):
        if page.evaluate(predicate): return
        page.wait_for_timeout(40)
    raise AssertionError((predicate,page.evaluate("msgs.slice(-3)")))

def start(page, config=cfg, location=None, marks=None):
    page.goto(origin+'index.html')
    until(page,"window.reader !== undefined",timeout=8000)
    page.evaluate("arg => reader('start',arg)",dict(config=config,location=location or {},bookmarks=marks or [],session="fixture"))
    until(page,"msgs.some(m=>m.type==='ready')",timeout=8000)

def command(page,key,arg):
    page.evaluate("([k,v])=>reader(k,v)",[key,arg])

def message_count(page):
    return page.evaluate("msgs.length")

def no_place_save_since(page,start):
    assert not page.evaluate("n => msgs.slice(n).some(m=>m.type==='place'&&m.value.save)",start)

def measure(page):
    return page.evaluate("""() => {
    const view=document.querySelector('foliate-view'), r=view.renderer
    const {doc}=r.getContents()[0], frame=doc.defaultView.frameElement.getBoundingClientRect()
    const range=doc.createRange(), rects=[]
    const clipped=[]
    const walk=doc.createTreeWalker(doc.body,NodeFilter.SHOW_TEXT)
    for(let n; (n=walk.nextNode());) {
        if (!n.data.trim()) continue
        range.selectNodeContents(n)
        for(const t of range.getClientRects()) {
            let x=frame.x+t.x,y=frame.y+t.y
            if(x+t.width>2 && x<innerWidth-2 && y+t.height>2 && y<innerHeight-2)
                rects.push([x,y,x+t.width,y+t.height])
            if(x+t.width>1 && x<innerWidth-1 &&
                ((y < -0.75 && y+t.height > 0.75) || (y < innerHeight && y+t.height > innerHeight+0.75)))
                clipped.push([Math.round(x),Math.round(y),Math.round(t.width),Math.round(t.height)])
        }
    }
    const min=i=>Math.min(...rects.map(t=>t[i])),max=i=>Math.max(...rects.map(t=>t[i]))
    const paragraph=[...doc.querySelectorAll('p')].find(p=>p.getClientRects().length && p.textContent.trim())
    const lineHeight=paragraph?parseFloat(getComputedStyle(paragraph).lineHeight):0
    return {width:innerWidth,height:innerHeight,page:r.page,total:r.pages-2,
            left:min(0),right:innerWidth-max(2),top:min(1),bottom:innerHeight-max(3),lines:rects.length,
            lineHeight,clipped}
    }""")

def run(page):
    report=[]
    for w,h in [(360,640),(390,844),(640,360)]:
        page.set_viewport_size(dict(width=w,height=h-62))
        start(page)
        first=measure(page)['total']//2-2
        for _ in range(first-2):
            command(page,'turn',True)
            page.wait_for_timeout(380)
        for i in range(5):
            command(page,'turn',True)
            page.wait_for_timeout(380)
            m=measure(page)
            print(m,flush=True)
            assert m['page']==first+i and m['total']>m['page']
            assert 18<=m['left']<=22 and 18<=m['right']<=22, m
            assert 0<=m['top']<=16 and 0<m['top']<=m['lineHeight'], m
            assert 0<=m['bottom']<=m['lineHeight']+0.75, m
            assert m['clipped']==[], m
            report.append(m)
            page.screenshot(path=out/f"{w}-p{first+i}.png")
    page.set_viewport_size(dict(width=360,height=578))
    for kind,changes in [('vertical',dict(vertical=True)),('scroll',dict(scroll=True)),('night',dict(tone=2)),('ink',dict(ink=True))]:
        start(page,dict(cfg,**changes))
        command(page,"turn",True)
        page.wait_for_timeout(400)
        if kind=='vertical':
            for _ in range(3):
                command(page,'turn',True)
                page.wait_for_timeout(400)
        m=measure(page)
        print(kind,m,flush=True)
        assert m['lines']>0
        if kind=='vertical': assert m['top']<=6 and m['bottom']<32
        page.screenshot(path=out/f"{kind}.png")
    (out/'metrics.json').write_text(json.dumps(report,indent=2),encoding='utf8')

def exercise(page):
    page.set_viewport_size(dict(width=360,height=578))
    start(page)
    command(page,'turn',True)
    page.wait_for_timeout(500)
    page.evaluate("""() => {
        const view=document.querySelector('foliate-view')
        const doc=view.renderer.getContents()[0].doc
        window.pick = (length=120) => {
            const text=[...doc.querySelectorAll("p")].find(p=>p.textContent.length>1000).firstChild
            const r=doc.createRange(), f=doc.defaultView.frameElement.getBoundingClientRect()
            let i=0
            for(;i<text.length-length;i++) {
                r.setStart(text,i);r.setEnd(text,i+1)
                const b=r.getBoundingClientRect()
                if(b.width>0 && f.x+b.left>35 && f.x+b.right<330 && f.y+b.top>40 && f.y+b.bottom<450) break
            }
            r.setEnd(text,i+length)
            const s=doc.getSelection()
            s.removeAllRanges()
            s.addRange(r)
        }
        window.hit = () => {
            const {overlayer}=view.renderer.getContents()[0]
            const b=overlayer.element.querySelector('rect')?.getBoundingClientRect()
            if (!b) return false
            return [b.left+5,b.top+.5]
        }
        window.overlayCount = () => view.renderer.getContents()[0].overlayer.element.children.length
        msgs.length=0
    }""")
    for i in range(20):
        page_before = page.evaluate("document.querySelector('foliate-view').renderer.page")
        length = 110 + (i % 5) * 11
        entry = message_count(page)
        page.evaluate("n => pick(n)", length)
        until(page,"msgs.at(-1)?.value?.phase==='selection'",timeout=1800)
        val=page.evaluate("msgs.at(-1).value")
        assert len(val['text'])==length and val['href'].startswith("epubcfi(")
        command(page,'clearSelection',True)
        assert page.evaluate("!document.querySelector('foliate-view').renderer.getContents()[0].doc.getSelection().toString()")
        assert page.evaluate("document.querySelector('foliate-view').renderer.page")==page_before
        no_place_save_since(page,entry)
    assert page.evaluate("msgs.at(-1)?.value?.phase==='idle'")
    mark=dict(id='fixture-highlight',highlight=True,href=val['href'],style='highlight',color=1)
    command(page,'marks',[mark])
    until(page,"overlayCount()===1",timeout=1800)
    page.mouse.click(*page.evaluate("hit()"))
    assert page.evaluate("msgs.at(-1).value.phase==='annotation' && msgs.at(-1).value.ids[0]==='fixture-highlight'"), page.evaluate('msgs.slice(-2)')
    assert page.evaluate("document.querySelector('foliate-view').renderer.page")==page_before
    page.screenshot(path=out/'marked.png')
    command(page,'clearSelection',True)
    mark.update(style='underline',color=2)
    command(page,'marks',[mark])
    assert page.evaluate("overlayCount()===1")
    page.mouse.click(*page.evaluate("hit()"))
    assert page.evaluate("msgs.at(-1).value.phase===\u0027annotation\u0027")
    assert page.evaluate("document.querySelector('foliate-view').renderer.page")==page_before
    page.screenshot(path=out/'underline.png')
    command(page,'clearSelection',True)
    command(page,'marks',[])
    assert page.evaluate("overlayCount()===0")
    assert page.evaluate("document.querySelector('foliate-view').renderer.page")==page_before
    assert page.evaluate("!msgs.some(m=>m.type==='bar'||(m.type==='place'&&m.value.save))")
    command(page,'marks',[mark])
    assert page.evaluate("overlayCount()===1")
    command(page,'config',dict(cfg,size=22))
    page.wait_for_timeout(600)
    assert page.evaluate("overlayCount()===1 && !msgs.some(m=>m.type==='place'&&m.value.save)")
    assert len(val['text']) in page.evaluate("""href => {
        const v=document.querySelector('foliate-view')
        return v.renderer.getContents().map(c=>v.resolveNavigation(href).anchor(c.doc)?.toString().length ?? -1)
    }""", val['href'])
    start(page,marks=[mark])
    until(page,"document.querySelector('foliate-view').renderer.getContents()[0].overlayer.element.children.length===1",timeout=2000)
    # A range crossing the visible page must retain both off-screen ends.
    command(page,'turn',True)
    page.wait_for_timeout(420)
    entry = message_count(page)
    page.evaluate("""() => {
        const {doc}=document.querySelector("foliate-view").renderer.getContents()[0]
        const n=[...doc.querySelectorAll("p")].find(p=>p.textContent.length>1000).firstChild
        const s=doc.getSelection(),r=doc.createRange()
        r.setStart(n,100);r.setEnd(n,800);s.removeAllRanges();s.addRange(r)
    }""")
    until(page,"msgs.at(-1)?.value?.phase==='selection'",1800)
    val=page.evaluate("msgs.at(-1).value")
    assert len(val['text'])==700
    command(page,'clearSelection',True)
    command(page,'marks',[dict(mark,href=val['href'])])
    page.wait_for_timeout(80)
    no_place_save_since(page,entry)
    assert page.evaluate("""() => {
        const v=document.querySelector('foliate-view')
        const {doc}=v.renderer.getContents()[0]
        return v.resolveNavigation(msgs.findLast(m=>m.value?.text?.length===700).value.href).anchor(doc).toString().length===700
    }""")
    command(page,'jump','c2.xhtml')
    page.wait_for_timeout(500)
    entry = message_count(page)
    page.evaluate("""() => {
        const {doc}=document.querySelector("foliate-view").renderer.getContents()[0]
        const ps=doc.querySelectorAll("p"),s=doc.getSelection(),r=doc.createRange()
        r.setStart(ps[1].firstChild,2);r.setEnd(ps[2].firstChild,6)
        s.removeAllRanges();s.addRange(r)
    }""")
    until(page,"msgs.at(-1)?.value?.phase==='selection'",1800)
    val=page.evaluate("msgs.at(-1).value")
    assert '天色将明' in val['text'] and '小镇' in val['text']
    assert not page.evaluate("window.__externalScript === true")
    command(page,'clearSelection',True)
    command(page,'marks',[dict(mark,href=val['href'])])
    page.wait_for_timeout(100)
    page.screenshot(path=out/'paragraphs.png')
    no_place_save_since(page,entry)
    command(page,'jump','c1.xhtml')
    page.wait_for_timeout(550)
    entry = message_count(page)
    page.evaluate("""() => {
        const {doc}=document.querySelector("foliate-view").renderer.getContents()[0]
        const n=doc.querySelector('h1').firstChild,s=doc.getSelection(),r=doc.createRange()
        r.setStart(n,0);r.setEnd(n,3);s.removeAllRanges();s.addRange(r)
    }""")
    until(page,"msgs.at(-1)?.value?.phase==='selection'",1800)
    val=page.evaluate("msgs.at(-1).value")
    assert val['vertical']
    command(page,'clearSelection',True)
    command(page,'marks',[dict(mark,href=val['href'])])
    page.wait_for_timeout(120)
    page.screenshot(path=out/'vertical-underline.png')
    assert page.evaluate("""() => {
        const {overlayer}=document.querySelector('foliate-view').renderer.getContents()[0]
        const r=overlayer.element.querySelector('rect').getBoundingClientRect()
        return r.height>r.width
    }""")
    no_place_save_since(page,entry)
    entry = message_count(page)
    page.evaluate("""() => {
        const {doc}=document.querySelector("foliate-view").renderer.getContents()[0]
        const n=doc.querySelector('ruby').firstChild,s=doc.getSelection(),r=doc.createRange()
        r.setStart(n,0);r.setEnd(n,2);s.removeAllRanges();s.addRange(r)
    }""")
    until(page,"msgs.at(-1)?.value?.phase==='selection'",1800)
    val=page.evaluate("msgs.at(-1).value")
    assert val['vertical'] and len(val['text'])==2
    command(page,'clearSelection',True)
    command(page,'marks',[dict(mark,href=val['href'])])
    page.wait_for_timeout(120)
    page.screenshot(path=out/'vertical-ruby-underline.png')
    assert page.evaluate("""() => {
        const {overlayer}=document.querySelector('foliate-view').renderer.getContents()[0]
        const r=overlayer.element.querySelector('rect').getBoundingClientRect()
        return r.height>r.width
    }""")
    no_place_save_since(page,entry)
    print('chapter-internal 700-character CFI roundtrip, cross-paragraph and vertical selection passed')
    print('20 varied selections + cancel, hit, edit, remove, restore, reflow anchor, resize and restart passed')
    print('vertical ruby selection/underline and untrusted EPUB resource blocking passed')

def eink_checks(page):
    page.set_viewport_size(dict(width=360,height=578))
    def styles():
        return page.evaluate("""() => {
            const view=document.querySelector('foliate-view'), r=view.renderer
            const {doc}=r.getContents()[0], s=doc.defaultView.getComputedStyle(doc.body)
            return {paper:getComputedStyle(document.body).backgroundColor, docBg:s.backgroundColor, text:s.color,
                    animated:r.hasAttribute('animated'), duration:r.getAttribute('turn-duration'),
                    filters:[...doc.querySelectorAll('img,svg')].map(el=>getComputedStyle(el).filter)}
        }""")
    start(page, dict(cfg))
    normal=styles()
    start(page, dict(cfg,eink=True))
    color=styles()
    assert color['paper']==normal['paper'] and color['docBg']==normal['docBg'] and color['text']==normal['text'], (normal,color)
    assert all(f=='none' for f in color['filters']), color
    assert not normal['animated'] and not color['animated'], (normal,color)
    assert normal['duration']=='0' and color['duration']=='0', (normal,color)
    # Optional smooth animation is phone-only and still keeps colors intact.
    start(page, dict(cfg,turnAnim=2))
    smooth=styles()
    assert smooth['animated'] and smooth['duration']=='240', smooth
    assert smooth['paper']==normal['paper'] and smooth['docBg']==normal['docBg'] and smooth['text']==normal['text'], (normal,smooth)
    start(page, dict(cfg,eink=True,turnAnim=2))
    eink_smooth=styles()
    assert not eink_smooth['animated'] and eink_smooth['duration']=='0', eink_smooth
    assert eink_smooth['paper']==normal['paper'] and eink_smooth['docBg']==normal['docBg'] and eink_smooth['text']==normal['text'], (normal,eink_smooth)
    page.screenshot(path=out/'eink-color-preserved.png')
    start(page, dict(cfg,eink=True,ink=True))
    mono=styles()
    assert mono['docBg']=='rgb(255, 255, 255)' and mono['text']=='rgb(0, 0, 0)', mono
    page.screenshot(path=out/'eink-monochrome-explicit.png')
    start(page, dict(cfg,eink=True,ink=False))
    page.evaluate("msgs.length=0")
    command(page,'turn',True)
    assert page.evaluate("msgs.filter(m=>m.type==='turned'&&m.value.changed).length")==1
    before=page.evaluate("msgs.filter(m=>m.type==='turned').length")
    command(page,'jump','c1.xhtml')
    command(page,'config',dict(cfg,eink=True,ink=False,size=22))
    page.wait_for_timeout(400)
    assert page.evaluate("msgs.filter(m=>m.type==='turned').length")==before, page.evaluate('msgs.slice(-6)')
    for _ in range(80):
        if page.evaluate("document.querySelector('foliate-view').renderer.atEnd"): break
        command(page,'turn',True)
        page.wait_for_timeout(60)
    count=page.evaluate("msgs.filter(m=>m.type==='turned').length")
    command(page,'turn',True)
    page.wait_for_timeout(100)
    assert page.evaluate("msgs.filter(m=>m.type==='turned').length")==count

    def turned_count():
        return page.evaluate("msgs.filter(m=>m.type==='turned').length")
    def delay_next(ms=220):
        page.evaluate("""ms => {
            const view=document.querySelector('foliate-view')
            window.originalNext=view.next
            view.next=async function(...args) {
                const result=await window.originalNext.apply(this,args)
                await new Promise(resolve=>setTimeout(resolve,ms))
                return result
            }
        }""", ms)
    def begin_pending_turn():
        page.evaluate("() => { window.pendingTurn=reader('turn',true) }")
        page.wait_for_timeout(40)
    def finish_pending_turn():
        page.evaluate("async () => { await window.pendingTurn }")
        page.wait_for_timeout(80)
    def select_text():
        page.evaluate("""() => {
            const doc=document.querySelector('foliate-view').renderer.getContents()[0].doc
            const p=[...doc.querySelectorAll('p')].find(p=>p.textContent.length>100)
            const text=p.firstChild, range=doc.createRange(), selection=doc.getSelection()
            range.setStart(text,0); range.setEnd(text,20)
            selection.removeAllRanges(); selection.addRange(range)
        }""")
    def fresh(eink=True):
        start(page,dict(cfg,eink=eink))
        page.evaluate("msgs.length=0")

    # Scrolling navigation changes the location but is not a committed page turn.
    start(page,dict(cfg,eink=True,scroll=True))
    page.evaluate("msgs.length=0")
    command(page,'turn',True)
    page.wait_for_timeout(200)
    assert turned_count()==0

    # A callback that resolves successfully without committing another page is ignored.
    fresh()
    page.evaluate("""() => {
        const view=document.querySelector('foliate-view')
        view.next=async () => { await new Promise(resolve=>setTimeout(resolve,120)); return false }
    }""")
    command(page,'turn',True)
    page.wait_for_timeout(150)
    assert turned_count()==0

    # A config reflow that starts during the turn makes that turn stale.
    fresh()
    delay_next()
    begin_pending_turn()
    command(page,'config',dict(cfg,eink=True,size=22))
    finish_pending_turn()
    page.wait_for_timeout(500)
    assert turned_count()==0, page.evaluate("msgs.filter(m=>m.type==='turned')")

    # A jump that starts during the turn invalidates the older next() callback.
    fresh()
    delay_next()
    begin_pending_turn()
    command(page,'jump','c2.xhtml')
    finish_pending_turn()
    assert turned_count()==0, page.evaluate("msgs.filter(m=>m.type==='turned')")

    # Opening the reader panel locks/selections and invalidates an in-flight turn.
    fresh()
    delay_next()
    begin_pending_turn()
    command(page,'panel',True)
    finish_pending_turn()
    assert turned_count()==0, page.evaluate("msgs.filter(m=>m.type==='turned')")
    command(page,'panel',False)

    # An active text selection blocks the turn before it starts.
    fresh()
    select_text()
    command(page,'turn',True)
    page.wait_for_timeout(100)
    assert turned_count()==0, page.evaluate("msgs.filter(m=>m.type==='turned')")
    command(page,'clearSelection',True)

    # Canceling a selection made during a turn still excludes that stale turn.
    fresh()
    delay_next()
    begin_pending_turn()
    select_text()
    command(page,'clearSelection',True)
    finish_pending_turn()
    assert turned_count()==0, page.evaluate("msgs.filter(m=>m.type==='turned')")

    # A normal completed turn still produces exactly one completed event.
    fresh()
    command(page,'turn',True)
    page.wait_for_timeout(100)
    assert turned_count()==1
    # Rapidly queued turns stay ordered, commit distinct CFIs once, and settle once each.
    fresh()
    before_page=page.evaluate("document.querySelector('foliate-view').renderer.page")
    page.evaluate("Promise.all([reader('turn',true),reader('turn',true),reader('turn',true)])")
    page.wait_for_timeout(50)
    assert turned_count()==3, page.evaluate("msgs.filter(m=>m.type==='turned')")
    saves=page.evaluate("msgs.filter(m=>m.type==='place'&&m.value.save)")
    assert len(saves)==3, saves
    assert len({m['value']['cfi'] for m in saves})==3, saves
    assert saves[-1]['value']['cfi']==page.evaluate("msgs.filter(m=>m.type==='turned').at(-1).value.cfi"), saves
    assert page.evaluate("document.querySelector('foliate-view').renderer.page")==before_page+3
    assert page.evaluate("msgs.filter(m=>m.type==='turned'&&m.value.chapterChanged).length")==0
    # Right and left tap zones still turn pages once each through the pointer path.
    fresh()
    before_page=page.evaluate("document.querySelector('foliate-view').renderer.page")
    page.mouse.click(340,330)
    page.wait_for_timeout(120)
    assert page.evaluate("document.querySelector('foliate-view').renderer.page")==before_page+1
    assert turned_count()==1
    page.mouse.click(20,330)
    page.wait_for_timeout(120)
    assert page.evaluate("document.querySelector('foliate-view').renderer.page")==before_page
    assert turned_count()==2
    print('eink color preservation, explicit monochrome, animation reduction and completed-turn accounting passed')


def anchor_checks(page):
    page.set_viewport_size(dict(width=360,height=578))
    def turned_count():
        return page.evaluate("msgs.filter(m=>m.type==='turned'&&m.value.changed).length")
    def saved_places():
        return page.evaluate("msgs.filter(m=>m.type==='place'&&m.value.save)")
    def last_place():
        return page.evaluate("msgs.filter(m=>m.type==='place').at(-1)?.value")

    start(page)
    for _ in range(2):
        command(page,'turn',True)
        page.wait_for_timeout(180)
    opened=page.evaluate("""() => {
        const v=document.querySelector('foliate-view'), r=v.renderer;
        const saved=msgs.filter(m=>m.type==='place'&&m.value.save);
        return {page:r.page, place:saved.at(-1)?.value};
    }""")
    assert opened['page']>=3 and opened['place'] and opened['place']['save'], opened
    target_page=opened['page']
    target_cfi=opened['place']['cfi']
    target_label=opened['place']['page']
    location={k:opened['place'][k] for k in ('cfi','href','percentage','page','signature')}

    # Reopening restores the same visible page, CFI and footer without a save.
    start(page,location=location)
    reopened=page.evaluate("""() => {
        const v=document.querySelector('foliate-view'), r=v.renderer;
        const last=msgs.filter(m=>m.type==='place').at(-1)?.value;
        return {page:r.page, last, live:v.lastLocation?.cfi, turned:msgs.filter(m=>m.type==='turned').length};
    }""")
    assert reopened['page']==target_page, reopened
    assert reopened['last'] and not reopened['last']['save'], reopened
    assert reopened['last']['cfi']==target_cfi==reopened['live'], reopened
    assert reopened['last']['page']==target_label, reopened
    assert reopened['turned']==0, reopened

    # The native reader sends panel(false) when loading finishes. It is a turn
    # barrier, not a user navigation, and must not invalidate startup recovery.
    command(page,'panel',False)

    # A delayed layout anchor relocation moves the visible page and reports it
    # without committing. The startup target is then re-anchored after settling.
    marker=message_count(page)
    page.evaluate("async () => { const r=document.querySelector('foliate-view').renderer; await r.scrollToAnchor(0); r.render(); }")
    until(page,
          "document.querySelector('foliate-view').renderer.page === %d && "
          "msgs.at(-1)?.type==='place' && msgs.at(-1).value.cfi === %s" % (target_page,json.dumps(target_cfi)),
          timeout=4000)
    page.wait_for_timeout(100)
    recent=page.evaluate("n => msgs.slice(n)",marker)
    places=[m['value'] for m in recent if m['type']=='place']
    assert any(not p['save'] and p['page'].startswith('1 / ') for p in places), places
    assert not any(m['type']=='turned' for m in recent), recent
    assert not any(p['save'] for p in places), places
    final=last_place()
    assert final['save'] is False and final['cfi']==target_cfi and final['page']==target_label, final
    assert page.evaluate("document.querySelector('foliate-view').renderer.page")==target_page
    print('startup target reconciled after delayed anchor relocation; passive place saves=0')

    # A native page key switches Android out of touch mode. Simulate WebView
    # giving the first footnote focus immediately before and during the turn.
    for before in (True,False):
        start(page)
        check=page.evaluate("""async before => {
            const r=document.querySelector('foliate-view').renderer
            const doc=r.getContents()[0].doc
            const link=doc.querySelector('a[href]')
            const focus=()=>link.focus({preventScroll:true})
            if(before) focus()
            const pending=reader('turn',true)
            if(!before) focus()
            await pending
            await new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(resolve)))
            return [r.page,doc.activeElement===link]
        }""",before)
        assert check == [2,False] and turned_count()==1 and len(saved_places())==1, check
    print('incidental link focus before and during first key did not rewind the page')

    # After resize, there is no startup target. WebView scrolls the overflow
    # container implicitly on keyboard focus without a Foliate relocation.
    start(page,location=location)
    page.evaluate("window.dispatchEvent(new Event('resize'))")
    page.wait_for_timeout(230)
    drift=page.evaluate("""async () => {
        const r=document.querySelector('foliate-view').renderer
        const before=r.page
        r.getContents()[0].doc.querySelector('a[href]').focus({preventScroll:true})
        r.scrollBy(-r.size,0)
        const transient=r.page
        await reader('turn',true)
        return {before, transient, after:r.page}
    }""")
    assert drift['transient'] < drift['before'] and drift['after']==drift['before']+1, drift
    assert turned_count()==1 and len(saved_places())==1
    print('post-resize native focus scroll corrected before turn',drift)

    # The very first turn overlaps the displaced anchor in the same JS task.
    # It must run once from the saved page, not from the transient first page.
    start(page,location=location)
    command(page,'panel',False)
    marker=message_count(page)
    before_saves=len(saved_places())
    page.evaluate("""async () => {
        const r=document.querySelector('foliate-view').renderer
        await r.scrollToAnchor(0)
        r.render()
        await reader('turn',true)
    }""")
    until(page,f"document.querySelector('foliate-view').renderer.page === {target_page+1}",timeout=3000)
    page.wait_for_timeout(80)
    assert turned_count()==1, page.evaluate("msgs.slice(-5)")
    assert len(saved_places())==before_saves+1, saved_places()
    committed=last_place()
    assert committed['save'] and committed['cfi']==page.evaluate("document.querySelector('foliate-view').lastLocation?.cfi"), committed
    print('turn overlapping startup reconciliation committed exactly once')

    # After user navigation invalidates the startup target, re-anchor/selection
    # relocations still update visible page/CFI/footer without saving or turning.
    marker=message_count(page)
    saves_before=len(saved_places())
    turns_before=turned_count()
    page.evaluate("""async () => {
        const r=document.querySelector('foliate-view').renderer;
        await r.scrollToAnchor(0.5);
        r.render();
        await new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(resolve)));
        await r.scrollToAnchor(0.25,true);
        await new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(resolve)));
    }""")
    page.wait_for_timeout(120)
    recent=page.evaluate("n => msgs.slice(n)",marker)
    visible=page.evaluate("""() => {
        const v=document.querySelector('foliate-view'), r=v.renderer;
        const last=msgs.filter(m=>m.type==='place').at(-1)?.value;
        return {page:r.page, pages:r.pages-2, live:v.lastLocation?.cfi, last};
    }""")
    assert not any(m['type']=='turned' for m in recent), recent
    assert not any(m['type']=='place' and m['value']['save'] for m in recent), recent
    assert len(saved_places())==saves_before and turned_count()==turns_before
    assert visible['last'] and visible['last']['save'] is False, visible
    assert visible['last']['cfi']==visible['live'], visible
    assert visible['last']['page']==f"{visible['page']} / {visible['pages']}", visible
    print('anchor and selection relocations update visible page/CFI/footer with no save or turn')


def startup_checks(page):
    """Android can expose a short viewport before system bars hide on reopen."""
    page.set_viewport_size(dict(width=360,height=578))
    config=dict(cfg,fastPages=True,eink=False,keys=True)

    def status():
        return page.evaluate("""() => {
            const v=document.querySelector('foliate-view'), r=v.renderer;
            const places=msgs.filter(m=>m.type==='place');
            return {page:r.page,pages:r.pages-2,live:v.lastLocation?.cfi,
                last:places.at(-1)?.value,saves:places.filter(m=>m.value.save).length,
                turns:msgs.filter(m=>m.type==='turned'&&m.value.changed).length};
        }""")

    start(page,config=config)
    for _ in range(5):
        command(page,'turn',True)
        page.wait_for_timeout(180)
    opened=status()
    place=opened['last']
    assert opened['page']==6 and place and place['save'], opened
    target_page=opened['page']
    target_total=opened['pages']
    target_cfi=place['cfi']
    target_label=place['page']
    location={k:place[k] for k in ('cfi','href','percentage','page','signature')}

    # The bars-visible viewport is too short for the saved full-height layout.
    # It must not publish the transient first character as a new page, and
    # retracting the bars must return to the persisted page without a save/turn.
    page.set_viewport_size(dict(width=360,height=490))
    start(page,config=config,location=location)
    short=status()
    assert short['page']!=target_page, short
    assert short['pages']!=target_total and short['last']['signature']!=location['signature'], short
    assert short['saves']==short['turns']==0 and short['last']['save'] is False, short
    page.set_viewport_size(dict(width=360,height=578))
    until(page,
          "document.querySelector('foliate-view').renderer.page === %d && "
          "msgs.filter(m=>m.type==='place').at(-1)?.value.cfi === %s && "
          "msgs.filter(m=>m.type==='place').at(-1)?.value.page === %s && "
          "msgs.filter(m=>m.type==='place').at(-1)?.value.signature === %s && "
          "msgs.filter(m=>m.type==='place').at(-1)?.value.save === false" %
          (target_page,json.dumps(target_cfi),json.dumps(target_label),json.dumps(location['signature'])),
          5000)
    page.wait_for_timeout(160)
    restored=status()
    assert restored['page']==target_page, restored
    assert restored['live']==target_cfi, restored
    assert restored['last']['cfi']==target_cfi and restored['last']['page']==target_label, restored
    assert restored['last']['signature']==location['signature'] and not restored['last']['save'], restored
    assert restored['saves']==restored['turns']==0, restored
    print('startup short viewport %d / %d -> bars hidden %s; CFI exact; saves=0 turns=0' %
          (short['page'],short['pages'],target_label))

    # One native pagination key right after reopening at page 6 advances exactly
    # one page. WebView's incidental first-footnote focus must not rewind it.
    for before in (True,False):
        start(page,config=config,location=location)
        check=page.evaluate("""async before => {
            const v=document.querySelector('foliate-view'), r=v.renderer;
            const doc=r.getContents()[0].doc, link=doc.querySelector('a[href]');
            const focus=()=>link.focus({preventScroll:true});
            if(before) focus();
            const pending=reader('turn',true);
            if(!before) focus();
            await pending;
            await new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(resolve)));
            const places=msgs.filter(m=>m.type==='place'), saved=places.filter(m=>m.value.save);
            return {page:r.page,label:places.at(-1)?.value.page,linkFocused:doc.activeElement===link,
                saves:saved.length,turns:msgs.filter(m=>m.type==='turned'&&m.value.changed).length,
                saved:saved.at(-1)?.value,live:v.lastLocation?.cfi};
        }""",before)
        assert check['page']==target_page+1, check
        assert check['label']==f"{target_page+1} / {target_total}", check
        assert not check['linkFocused'], check
        assert check['saves']==check['turns']==1, check
        assert check['saved']['cfi']==check['live'] and check['saved']['page']==check['label'], check
    print('reopen %s: one pagination key with footnote focus before/during -> %d / %d; saves=1 turns=1' %
          (target_label,target_page+1,target_total))

    # WebView can move focus a frame before the page key reaches the bridge.
    # Static columns must not even transiently disclose the footnote column.
    start(page,config=config,location=location)
    separated=page.evaluate("""async () => {
        const v=document.querySelector('foliate-view'), r=v.renderer;
        const doc=r.getContents()[0].doc, link=doc.querySelector('a[href]');
        const base=r.page, cfi=v.lastLocation?.cfi, pages=[];
        const record=e=>pages.push([r.page,e.detail.reason]);
        r.addEventListener('relocate',record);
        link.focus({preventScroll:true});
        await new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(resolve)));
        await new Promise(resolve=>setTimeout(resolve,80));
        const afterFocus=r.page, focusCfi=v.lastLocation?.cfi, focusPages=pages.slice();
        await reader('turn',true);
        await new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(resolve)));
        r.removeEventListener('relocate',record);
        const places=msgs.filter(m=>m.type==='place'), saved=places.filter(m=>m.value.save);
        return {base,cfi,afterFocus,focusCfi,focusPages,page:r.page,label:places.at(-1)?.value.page,
            saves:saved.length,turns:msgs.filter(m=>m.type==='turned'&&m.value.changed).length,
            saved:saved.at(-1)?.value,live:v.lastLocation?.cfi};
    }""")
    assert separated['base']==target_page and separated['afterFocus']==target_page, separated
    assert separated['cfi']==target_cfi==separated['focusCfi'], separated
    assert all(row[0]==target_page for row in separated['focusPages']), separated
    assert separated['page']==target_page+1 and separated['label']==f"{target_page+1} / {target_total}", separated
    assert separated['saves']==separated['turns']==1, separated
    assert separated['saved']['cfi']==separated['live'], separated
    print('reopen %s: frame-separated footnote focus kept page/CFI; next key -> %d / %d; saves=1' %
          (target_label,target_page+1,target_total))

    # Once a committed turn has retired the startup opening, an incidental
    # footnote focus must still stay on that committed column for the next key.
    start(page,config=config,location=location)
    command(page,'turn',True)
    page.wait_for_timeout(180)
    committed=status()
    assert committed['page']==target_page+1 and committed['saves']==committed['turns']==1, committed
    after_recovery=page.evaluate("""async () => {
        const v=document.querySelector('foliate-view'), r=v.renderer;
        const doc=r.getContents()[0].doc, link=doc.querySelector('a[href]');
        const base=r.page, cfi=v.lastLocation?.cfi, pages=[];
        const record=e=>pages.push([r.page,e.detail.reason]);
        r.addEventListener('relocate',record);
        const count=()=>({saves:msgs.filter(m=>m.type==='place'&&m.value.save).length,
            turns:msgs.filter(m=>m.type==='turned'&&m.value.changed).length});
        const before=count();
        link.focus({preventScroll:true});
        await new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(resolve)));
        await new Promise(resolve=>setTimeout(resolve,80));
        const afterFocus=r.page, focusCfi=v.lastLocation?.cfi, focusPages=pages.slice(), focusCount=count();
        await reader('turn',true);
        await new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(resolve)));
        r.removeEventListener('relocate',record);
        const places=msgs.filter(m=>m.type==='place'), saved=places.filter(m=>m.value.save);
        return {base,cfi,before,afterFocus,focusCfi,focusPages,focusCount,page:r.page,
            label:places.at(-1)?.value.page,saves:saved.length,
            turns:msgs.filter(m=>m.type==='turned'&&m.value.changed).length,
            saved:saved.at(-1)?.value,live:v.lastLocation?.cfi};
    }""")
    assert after_recovery['base']==target_page+1, after_recovery
    assert after_recovery['afterFocus']==target_page+1, after_recovery
    assert after_recovery['cfi']==after_recovery['focusCfi'], after_recovery
    assert all(row[0]==target_page+1 for row in after_recovery['focusPages']), after_recovery
    assert after_recovery['focusCount']==after_recovery['before']=={'saves':1,'turns':1}, after_recovery
    assert after_recovery['page']==target_page+2, after_recovery
    assert after_recovery['label']==f"{target_page+2} / {target_total}", after_recovery
    assert after_recovery['saves']==2 and after_recovery['turns']==2, after_recovery
    assert after_recovery['saved']['cfi']==after_recovery['live'], after_recovery
    print('post-turn static focus stayed on %s; next key -> %s; saves=2 turns=2' %
          (f"{target_page+1} / {target_total}",f"{target_page+2} / {target_total}"))

    # The first key can arrive before the bars-hidden startup reflow finishes;
    # it must wait once from the restored page and not turn from the short page.
    page.set_viewport_size(dict(width=360,height=490))
    start(page,config=config,location=location)
    page.set_viewport_size(dict(width=360,height=578))
    overlap=page.evaluate("""async () => {
        window.dispatchEvent(new Event('resize'));
        const v=document.querySelector('foliate-view'), r=v.renderer;
        const before={page:r.page};
        await reader('turn',true);
        await new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(resolve)));
        const places=msgs.filter(m=>m.type==='place'), saved=places.filter(m=>m.value.save);
        return {before,page:r.page,label:places.at(-1)?.value.page,saves:saved.length,
            turns:msgs.filter(m=>m.type==='turned'&&m.value.changed).length,
            saved:saved.at(-1)?.value,live:v.lastLocation?.cfi};
    }""")
    assert overlap['before']['page']==target_page, overlap
    assert overlap['page']==target_page+1 and overlap['label']==f"{target_page+1} / {target_total}", overlap
    assert overlap['saves']==overlap['turns']==1, overlap
    assert overlap['saved']['cfi']==overlap['live'] and overlap['saved']['page']==overlap['label'], overlap
    print('bars-hidden reflow + overlapping single key: %d -> %d; saves=1 turns=1' %
          (target_page,target_page+1))



if __name__=='__main__':
    with sync_playwright() as pw:
        browser=pw.chromium.launch(channel=os.environ.get("QUILLLEAF_BROWSER_CHANNEL", "chrome"),headless=True,args=["--disable-background-networking"])
        page=browser.new_page(device_scale_factor=1,service_workers='block')
        page.route('**/*',route)
        page.add_init_script("window.msgs=[];window.Siwu={post:s=>msgs.push(JSON.parse(s))}")
        page.on('request',lambda r: external_attempts.append(r.url)
                if not r.url.startswith(origin) and not r.url.startswith(('blob:','data:')) else None)
        page.on('pageerror',lambda e:print('error',e))
        page.on('console',lambda m:print(m.text) if m.type=='error' else None)
        import sys
        if "--annotations" in sys.argv: exercise(page)
        else:
            run(page)
            eink_checks(page)
            anchor_checks(page)
            startup_checks(page)
        assert external_network==[], external_network
        print('external network requests: 0; blocked attempts:', len(external_attempts))
        browser.close()
