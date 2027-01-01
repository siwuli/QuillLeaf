"""Full-font parity and rare-glyph fallback in the real Foliate iframe."""
import os
from reader_browser import cfg, origin, start, route, sync_playwright, external_network
from pathlib import Path

with sync_playwright() as pw:
    browser=pw.chromium.launch(channel=os.environ.get("QUILLLEAF_BROWSER_CHANNEL", "chrome"),headless=True,args=["--disable-background-networking"])
    page=browser.new_page(viewport={"width":390,"height":784}, service_workers="block")
    page.route("**/*",route)
    page.add_init_script("window.msgs=[];window.Siwu={post:s=>msgs.push(JSON.parse(s))}")
    for style,slot in (("Serif",1),("Sans",2)):
        url=origin+"typefaces/Noto"+style+"CJKsc-Regular.otf"
        start(page,dict(cfg,font=slot,fontUrl=url,fontFormat='opentype'))
        result=page.evaluate("""async () => {
            const r=document.querySelector('foliate-view').renderer
            const d=r.getContents()[0].doc
            const getFaces=()=>Array.from(d.fonts).filter(f=>f.family.includes('Siwu_'))
            const compact=getFaces().find(f=>f.family.includes('QuillLeafText'))
            const full=getFaces().find(f=>f.family.includes('Noto'))
            const p=d.querySelector('p'), style=d.defaultView.getComputedStyle(p)
            const first=style.fontFamily
            const initial=[compact.status,full.status]
            p.textContent='龘'
            p.getBoundingClientRect()
            await d.fonts.ready
            const fallback=full.status
            const canvas=d.createElement('canvas')
            canvas.width=800; canvas.height=80
            const ctx=canvas.getContext('2d',{willReadFrequently:true})
            const paint=(family,text)=>{
                ctx.clearRect(0,0,800,80)
                ctx.font='32px '+family
                ctx.fillText(text,10,54)
                return canvas.toDataURL()
            }
            const text='山川异域，风月同天。かな漢字 Aa 123'
            return {initial,first,fallback,
                match:paint(compact.family,text)===paint(full.family,text),
                rare:paint(first,'龘')===paint(full.family,'龘')}
        }""")
        print(style,result,flush=True)
        assert result['initial']==['loaded','unloaded'] and result['fallback']=='loaded',result
        assert result['match'] and result['rare'] and 'QuillLeafText' in result['first']
    assert not external_network
    browser.close()
