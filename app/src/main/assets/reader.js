import './foliate/view.js'
import { Overlayer } from './foliate/overlayer.js'

Map.groupBy ??= (xs, fn) => {
    let i = 0
    const groups = new Map()
    for (const value of xs) {
        const key=fn(value,i++)
        if(!groups.has(key)) groups.set(key,[])
        groups.get(key).push(value)
    }
    return groups
}
Object.groupBy ??= (xs, fn) => {
    const result = Object.create(null)
    let i = 0
    for (const x of xs) (result[fn(x, i++)] ??= []).push(x)
    return result
}
const send = (type, value) => Siwu.post(JSON.stringify({ type, value }))
const view = document.createElement('foliate-view')
document.body.append(view)
let prefs, marks, ready = false, moved = false, selection, restoredPercent = null
let previousSection = null
let stableCfi="", generation=0
let lastCfi = '', lastSave = '', reflow
const scrolling = () => prefs.scroll && !prefs.ink
const signal = () => { if (ready) { moved = true; restoredPercent = null } }
const turn = async forward => {
    signal()
    return forward ? view.next() : view.prev()
}
function paint() {
    const r = view.renderer
    const { ink, tone, font, size, height, space, bold, vertical } = prefs
    const edge=Math.max(22,prefs.edge)
    const [paper, text] = ink ? ['#fff','#000'] :
        [['#fcfbf7','#262521'],['#f2e6cd','#463924'],['#171a1b','#dcdad2']][tone]
    document.body.style.background = paper
    view.style.cssText='display:block;position:fixed;inset:0;width:100vw;height:'+innerHeight+'px;'
    r.style.cssText='display:block;width:100vw;height:'+innerHeight+'px;'
    r.toggleAttribute('animated', !ink)
    r.setAttribute('flow', scrolling() ? 'scrolled' : 'paginated')
    r.setAttribute('margin', edge+'px')
    r.setAttribute('gap', Math.min(20,prefs.edge*100/innerWidth)+'%')
    r.setAttribute('max-column-count',innerWidth>=840?'2':'1')
    const family = ['', 'serif', 'sans-serif', 'monospace'][font]
    r.setStyles?.(`
        :root,body { background:${paper}!important; color:${text}!important; font-size:${size}px!important;
            ${vertical ? 'writing-mode:vertical-rl!important;' : ''} }
        body,p,li,blockquote { ${family ? 'font-family:'+family+'!important;' : ''}
            ${bold ? 'font-weight:700!important;' : ''}
            ${height>10 ? 'line-height:'+Math.max(1.1,height/10)+'!important;' : ''} }
        ${space ? 'p { margin-block-end:'+space/10+'em!important; }' : ''}
        ${ink || tone===2 ? 'p,span,div,a,h1,h2,h3,rt {color:inherit!important;background-color:transparent!important;}' : ''}
        rt {font-size:0.55em}
        img,svg {object-fit:contain; ${ink ? 'filter:grayscale(1);' : ''}}
        a {text-decoration:underline}
    `)
}
function toc(items,depth=0) {
    return (items??[]).flatMap(x=>[...(x.href?[{name:'　'.repeat(depth)+x.label,href:x.href}]:[]), ...toc(x.subitems,depth+1)])
}
function tap(x) {
    if (x < prefs.zone/100) turn(prefs.reverse)
    else if (x > 1-prefs.zone/100) turn(!prefs.reverse)
    else send('bar',true)
}
function keyFocus(doc) {
    for(const link of doc.querySelectorAll('a[href]')) {
        if(prefs.keys && !link.hasAttribute('tabindex')) {
            link.tabIndex=-1
            link.dataset.siwuKey='1'
        } else if(!prefs.keys && link.dataset.siwuKey) {
            link.removeAttribute('tabindex')
            delete link.dataset.siwuKey
        }
    }
}
function gestures(doc,index) {
    keyFocus(doc)
    let start, swiped=false

    doc.addEventListener('touchstart',e=>{
        start=e.changedTouches[0]
        swiped=false
    },true)
    doc.addEventListener('touchmove',e=>{
        if (!start) return
        if (Math.abs(e.touches[0].screenX-start.screenX)>9 || Math.abs(e.touches[0].screenY-start.screenY)>9) {
            swiped=true
            signal()
        }
        if(prefs.ink) {e.stopImmediatePropagation(); if(swiped) e.preventDefault()}
    },{capture:true,passive:false})
    doc.addEventListener('touchend',e=>{
        if(!prefs.ink) return
        e.stopImmediatePropagation()
        if(!start || !swiped) return
        const dx=e.changedTouches[0].screenX-start.screenX
        const dy=e.changedTouches[0].screenY-start.screenY
        if(Math.max(Math.abs(dx),Math.abs(dy))>35) turn((Math.abs(dx)>Math.abs(dy)?dx:dy)<0)
    },true)
    doc.addEventListener('click', e=>{
        if (e.target.closest('a')) {signal();return}
        if (swiped || !doc.getSelection().isCollapsed) return
        const frame=doc.defaultView.frameElement
        tap((e.clientX+frame.getBoundingClientRect().left)/innerWidth)
    })
    doc.addEventListener('selectionchange',()=>{
        const s=doc.getSelection()
        if(!s?.isCollapsed && s.rangeCount && s.toString().trim()) {
            const rect=s.getRangeAt(0).getBoundingClientRect()
            const fy=doc.defaultView.frameElement.getBoundingClientRect().top
            selection={top:(fy+rect.top)/innerHeight,bottom:(fy+rect.bottom)/innerHeight,name:s.toString().slice(0,100),href:view.getCFI(index,s.getRangeAt(0)),highlight:true}
            send('selection',selection)
        } else send('selection',null)
    })
}
view.addEventListener('click',e=>{if(ready)tap(e.clientX/innerWidth)})
view.addEventListener('load',e=>gestures(e.detail.doc,e.detail.index))
view.addEventListener('external-link',e=>e.preventDefault())
view.addEventListener('draw-annotation',({detail:{draw}})=>draw(Overlayer.highlight,{color:prefs.ink?'gray':'#e6b647'}))
view.addEventListener('create-overlay',()=> {
    for (const m of marks) if (m.highlight) view.addAnnotation({value:m.href})
})
view.addEventListener('relocate',({detail:d})=>{
    const r=view.renderer
    const pos={cfi:d.cfi,href:d.pageItem?.href??d.tocItem?.href??'',percentage:restoredPercent ?? Math.max(0,Math.min(100,100*(d.fraction??0)))}

    const page=scrolling()?'':r.pages>2 ? r.page+' / '+(r.pages-2) : ''
    const name=d.tocItem?.label || '第 '+((d.section?.current??0)+1)+' 章'
    lastCfi=d.cfi
    const save=ready && !reflow && moved && !!d.cfi && d.cfi!==lastSave
    if(save) stableCfi=lastSave=d.cfi
    const signature=[innerWidth,innerHeight,prefs.size,prefs.edge,prefs.space,prefs.height,prefs.font,prefs.bold,prefs.vertical].join('/')
    const section=d.section?.current ?? null
    const chapterChanged=previousSection!=null && section!==previousSection
    previousSection=section
    const picture=save && prefs.ink && view.renderer.getContents().some(({doc})=>{
        const frame=doc.defaultView.frameElement.getBoundingClientRect()
        return [...doc.images].some(img=>{
            const rect=img.getBoundingClientRect()
            return rect.width*rect.height>12000 && rect.right+frame.left>0 && rect.left+frame.left<innerWidth &&
                rect.bottom+frame.top>0 && rect.top+frame.top<innerHeight
        })
    })
    send('place',{...pos,page,name,save,signature,section,chapterChanged,picture})
    if(save && !scrolling()) moved=false
})
window.addEventListener("error",e=>console.error(e.message,e.error?.stack))
async function start({config,location,bookmarks}) {
    prefs=config
    marks=bookmarks
    const blob=await (await fetch('/book.epub')).blob()
    await view.open(new File([blob],'book.epub',{type:'application/epub+zip'}))

    send('toc',toc(view.book.toc))
    paint()
    if(location.cfi && location.cfi.startsWith('epubcfi(')) {
        restoredPercent=location.percentage
        await view.goTo(location.cfi)
        if(!lastCfi) restoredPercent=null
    }
    if(!lastCfi) {
        if(location.percentage>0) await view.goToFraction(Math.min(.999999,location.percentage/100))
        else await view.init({showTextStart:false})
    }
    const signature=[innerWidth,innerHeight,prefs.size,prefs.edge,prefs.space,prefs.height,prefs.font,prefs.bold,prefs.vertical].join('/')
    // Same device only. Some vertical image ranges begin on the previous page.
    if(!scrolling() && location.signature===signature && location.page) {
        const [target,count]=location.page.split(' / ').map(Number)
        const r=view.renderer
        await new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(resolve)))
        if(count===r.pages-2 && target>0 && target<=count && Math.abs(target-r.page)<=2 && target!==r.page)
            await r.scrollToAnchor((target-1)/Math.max(1,count-1))
    }
    stableCfi=lastSave=lastCfi
    ready=true
    send('ready',true)
}
async function command(type,arg) {
    if(type==='start') return start(arg)
    if(!ready) return
    if(type==='config') {
        if(JSON.stringify(prefs)===JSON.stringify(arg))return
        const anchor=stableCfi || lastCfi
        moved=false
        const current=++generation
        clearTimeout(reflow?.timer)
        reflow={anchor}
        prefs=arg
        for(const {doc} of view.renderer.getContents()) keyFocus(doc)
        paint()
        reflow.timer=setTimeout(async()=>{
            if(current!==generation)return
            try {
                if(anchor)await view.goTo(anchor)
                // Reflow itself is not a user move; sync markers so the next turn saves the new page.
                if(current===generation && lastCfi) stableCfi=lastSave=lastCfi
            }
            finally { if(current===generation){reflow=null;moved=false} }
        },85)
        return
    }
    if(reflow && ['turn','jump','fraction'].includes(type)) {
        clearTimeout(reflow.timer)
        generation++
        reflow=null
    }
    if(type==='turn') await turn(arg)
    if(type==='jump') {signal();await view.goTo(arg)}
    if(type==='fraction') {signal();await view.goToFraction(Math.min(.999999,arg))}
    if(type==='marks') {
        for(const m of marks) if(m.highlight) await view.deleteAnnotation({value:m.href})
        marks=arg
        for(const m of marks) if(m.highlight) await view.addAnnotation({value:m.href})
        for(const {doc} of view.renderer.getContents()) doc.getSelection()?.removeAllRanges()
    }
    if(type==='search') {
        const found=[]
        for await(const group of view.search({query:arg,drawOptions:{color:prefs.ink?'black':'#48785e',width:2}})) {
            for(const item of group.subitems??[]) {
                const {pre,match,post}=item.excerpt
                found.push({name:pre.slice(-12)+match+post.slice(0,24), href:item.cfi})
                if(found.length>=100) break
            }
            if(found.length>=100) break
        }
        send('results',found)
    }
}
window.addEventListener('resize',()=>{ if(ready) { moved=false;paint() } })
window.reader=(type,arg)=>command(type,arg).catch(error=>{console.error(String(error),error.stack);send('error',type)})
send('boot',true)
