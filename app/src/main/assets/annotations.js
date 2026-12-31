import { Overlayer } from './foliate/overlayer.js'

// Ranges and screen coordinates live only in this document. A stored ID is
// distinct from its CFI, so a bookmark and a highlight can share a location.
export function annotationLayer(view, send, prefs, suspendNavigation) {
    let session, epoch = 0, seq = 0, current, timer, touching = false, active = '', blocked = false
    let records = new Map()
    const painted = new WeakMap()
    const contents = () => view.renderer?.getContents?.() ?? []
    const emit = (phase, data = {}) =>
        send('interaction', { session, epoch, seq: ++seq, phase, ...data })
    const locked = () => blocked || !!active || !!current?.getSelection()?.toString()
    function clear() {
        clearTimeout(timer)
        active = ''
        touching = false
        for (const {doc} of contents()) doc?.getSelection()?.removeAllRanges()
        emit('idle')
    }
    function bounds(doc, range) {
        const frame = doc.defaultView.frameElement.getBoundingClientRect()
        const rects = Array.from(range.getClientRects(), r => ({
            x: frame.x + r.x, y: frame.y + r.y, w:r.width, h:r.height
        })).filter(r => r.x+r.w > 1 && r.x < innerWidth-1 && r.y+r.h > 1 && r.y < innerHeight-1)
        if (!rects.length) return null
        const first = rects[0], last = rects[rects.length-1]
        const vertical = getComputedStyle(doc.body).writingMode.startsWith('vertical')
        const top = Math.min(...rects.map(r => r.y)), bottom = Math.max(...rects.map(r => r.y+r.h))
        return {top: Math.max(0,top/innerHeight), bottom: Math.min(1,bottom/innerHeight),
            x: (first.x + last.x + last.w)/(2*innerWidth), vertical,
            left: Math.min(first.x,last.x)/innerWidth, right:Math.max(first.x+first.w,last.x+last.w)/innerWidth}
    }
    function activate(ids, range) {
        const doc = range.startContainer.ownerDocument
        if (blocked || doc !== current) return
        if (range.toString().length > 250000) { send('selectionLimit',{session,epoch}); return }
        const rect = bounds(doc, range)
        if (!rect) return
        suspendNavigation()
        active = 'annotation'
        emit(active, {...rect, ids, text:range.toString()})
    }
    view.addEventListener('show-annotation', ({detail:{value,range}}) => {
        const hit = records.get(value) ?? [...records.values()].find(m => m.href === value)
        if (hit && range) activate([hit.id],range)
    })
    // Use the Foliate overlayer directly. Its key is the stable ID, its Range
    // comes from the CFI resolver. Search has its own keys and lifecycle.
    async function redraw() {
        const batch = records, generation = epoch
        for (const {doc,overlayer,index} of contents()) {
            if (!overlayer || !doc) continue
            const drawn = painted.get(doc) ?? new Map()
            painted.set(doc, drawn)
            for (const id of drawn.keys()) if (!batch.has(id)) {
                overlayer.remove(id)
                drawn.delete(id)
            }
            const {ink,tone} = prefs()
            const colors = tone === 2 || tone === 4 ? ['#ffd57e','#78d9ad','#8ebfff','#ffa4ac']
                : ['#d79213','#369567','#337ccc','#d24d67']
            for (const [id,mark] of batch) {
                const key = [mark.href,mark.style,mark.color,ink,tone].join('|')
                if (drawn.get(id)?.key === key) continue
                try {
                    const target = await view.resolveNavigation(mark.href)
                    if (generation !== epoch || batch !== records || doc !== current) return
                    if (target?.index !== index) continue
                    const range = target.anchor(doc)
                    if (!range?.getClientRects || range.collapsed) throw Error()
                    const line = mark.style === 'underline'
                    overlayer.add(id,range,line ? Overlayer.underline : Overlayer.highlight,{
                        writingMode:getComputedStyle(doc.body).writingMode,
                        color:ink ? (line ? '#000' : '#808080') : colors[mark.color] ?? colors[0],width:2
                    })
                    drawn.set(id,{key,range})
                } catch { send('annotationError',{session,epoch,id}) }
            }
        }
    }
    function update(items) {
        records = new Map(items.filter(m => m.highlight && m.id).map(m => [m.id,m]))
        return redraw()
    }
    view.addEventListener('create-overlay', () => queueMicrotask(redraw))
    function attach(doc,index) {
        clearTimeout(timer)
        current = doc
        epoch++
        active = ''
        touching = false
        emit('idle')
        const settle = () => {
            clearTimeout(timer)
            if (current !== doc || active === 'annotation' || blocked) return
            const sel = doc.getSelection()
            if (!sel?.rangeCount || sel.isCollapsed || !sel.toString().trim()) {
                if (active && !touching) clear()
                return
            }
            suspendNavigation()
            if (active !== 'selecting') emit('selecting')
            active = 'selecting'
            if (touching) return
            timer = setTimeout(() => {
                if (current !== doc || touching || active !== 'selecting' || sel.isCollapsed) return
                const range = sel.getRangeAt(0), rect = bounds(doc,range)
                if (!rect) { clear(); return }
                const text = sel.toString()
                if (text.length > 250000) { send('selectionLimit',{session,epoch}); clear(); return }
                try {
                    const href = view.getCFI(index,range)
                    active = 'selection'
                    emit(active,{...rect,href,text})
                } catch { send('annotationError',{session,epoch}); clear() }
            },95)
        }
        let wasSelecting = false
        doc.addEventListener('selectionchange',settle)
        doc.addEventListener('pointerdown', () => { wasSelecting = locked() },true)
        doc.addEventListener('touchstart', () => {
            wasSelecting = locked()
            touching = true
            clearTimeout(timer)
        },true)
        const end = e => {
            touching = false
            if (locked() || wasSelecting) {
                // Do not preventDefault: native text selection owns its handles.
                e.stopImmediatePropagation()
                settle()
            }
        }
        doc.addEventListener('touchmove', e => {
            if (locked() || wasSelecting) e.stopImmediatePropagation()
        },{capture:true,passive:true})
        doc.addEventListener('touchend',end,true)
        doc.addEventListener('touchcancel',end,true)
        doc.addEventListener('click',e => {
            if (doc !== current) return
            const consume = () => { e.stopImmediatePropagation(); e.preventDefault() }
            if (locked() || wasSelecting) {
                consume()
                wasSelecting = false
                if (active === 'annotation' || !doc.getSelection()?.toString()) clear()
                return
            }
            const hits = []
            for (const [id,{range}] of painted.get(doc) ?? []) {
                if (Array.from(range.getClientRects()).some(r => e.clientX>=r.left && e.clientX<r.right &&
                    e.clientY>=r.top && e.clientY<r.bottom)) hits.push([id,range])
            }
            if (hits.length) {
                consume()
                activate(hits.map(h=>h[0]),hits[0][1])
            }
        },true)
    }
    return {attach,locked,clear,update,redraw,
        init: (key,items) => {session=key;update(items)},
        block: value => {blocked=value; if (value) clear()}}
}
