"""Same EPUB, content, CFI and frame pixels. Inspect actual overflow and dispatch from input."""
from reader_browser import *
from PIL import Image, ImageChops

def frame(p):
    return Image.open(io.BytesIO(p.screenshot())).convert('RGB')

def info(p):
    return p.evaluate("""() => {
        const r=document.querySelector('foliate-view').renderer
        const box=r.getContents()[0].doc.defaultView.frameElement.parentElement.parentElement
        const place=msgs.filter(m=>m.type==='place').at(-1).value
        return {page:r.page,pages:r.pages,cfi:place.cfi,label:place.page,
            fast:r.staticPages,scroll:[box.scrollLeft,box.scrollTop],anim:r.hasAttribute('animated'),
            saves:msgs.filter(m=>m.type==='place'&&m.value.save).length,
            turns:msgs.filter(m=>m.type==='turned').length}
    }""")

def sequence(p, fast, vertical):
    start(p,dict(cfg,vertical=vertical,fastPages=fast,eink=False))
    output=[]
    for i in range(6):
        if i==1:
            p.mouse.click(332,290)
        elif i:
            command(p,"turn",i<4)
        until(p,f"msgs.filter(m=>m.type==='turned').length==={i}",3000)
        current=info(p)
        print(fast,vertical,i,current['page'],current['scroll'],flush=True)
        assert current.pop('fast')==fast and not current.pop('anim')
        scroll=current.pop('scroll')
        if fast: assert scroll==[0,0]
        assert current['turns']==current['saves']==i,current
        output.append((current,frame(p)))
    return output

with sync_playwright() as pw:
    browser=pw.chromium.launch(channel='chrome',headless=True,args=['--disable-background-networking'])
    p=browser.new_page(viewport={'width':360,'height':578},device_scale_factor=1,service_workers='block')
    p.route('**/*',route)
    p.add_init_script("window.msgs=[];window.Siwu={post:s=>msgs.push(JSON.parse(s))}")
    for vertical in (False,True):
        normal=sequence(p,False,vertical)
        static=sequence(p,True,vertical)
        for (a,img),(b,alt) in zip(normal,static):
            assert a==b,(a,b)
            diff=ImageChops.difference(img,alt)
            assert not diff.getbbox(),diff.getbbox()
    start(p,dict(cfg,fastPages=True,scroll=True))
    assert not info(p)['fast']
    start(p,dict(cfg,fastPages=True,turnAnim=2))
    assert info(p)['fast'] and not info(p)['anim']
    command(p,'config',dict(cfg,fastPages=True,scroll=True))
    p.wait_for_timeout(350)
    assert not info(p)['fast']
    command(p,'config',dict(cfg,fastPages=True))
    p.wait_for_timeout(350)
    assert info(p)['fast'] and info(p)['scroll']==[0,0]
    print("static horizontal/vertical CFI and pixel parity; touch, keys, scroll fallback and mode switch passed")
    assert not external_network
    browser.close()
