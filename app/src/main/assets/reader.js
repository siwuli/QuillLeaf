import './foliate/view.js'
import { annotationLayer } from './annotations.js'

Map.groupBy ??= (xs, fn) => {
    let i = 0
    const groups = new Map()
    for (const value of xs) {
        const key = fn(value, i++)
        if (!groups.has(key)) groups.set(key, [])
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
const send = (type, value, extra) => Siwu.post(JSON.stringify({ type, value, ...extra }))
const view = document.createElement('foliate-view')
document.body.append(view)
let prefs, ready = false, moved = false, restoredPercent = null
const annotations = annotationLayer(view,send,()=>prefs,()=>{ moved=false; moveStartCfi='' })
let previousSection = null, lastSection = 0, chapters = []
let stableCfi = "", generation = 0, turnChain = Promise.resolve()
// Non-turn navigation and reflows invalidate a turn that was already in flight.
let navVersion = 0, barrierVersion = 0, navigationBusy = 0
// A non-user layout relocation invalidates in-flight page turns, and the
// logical startup location is reconciled after delayed layout settles.
let layoutEpoch = 0, startupTarget = null, startupToken = 0
let lastTurnChapter = false, lastTurnPicture = false
let lastCfi = '', lastSave = '', moveStartCfi = '', reflow
let activeTurnTrace = 0
// Use a separate CSS family for each actual file. Replacing a single face under the
// same name can leave a previous face visible while Android WebView reflows.
const faceName = url => 'Siwu_' + url.split('/').pop().replace(/[^a-zA-Z0-9]/g, '_')
const textNodes = 'p,div,li,blockquote,span,ruby,rb,rt,em,strong,b,i,a,h1,h2,h3,h4,h5,h6,td,th,figcaption'
const inlineFamilies = new WeakMap()
function applyTextFace(doc, family) {
    if (!doc?.body) return
    let originals = inlineFamilies.get(doc)
    if (originals) {
        for (const [element, value] of originals) element.style.setProperty('font-family', value, 'important')
        inlineFamilies.delete(doc)
    }
    if (!family) return
    // An inline !important declaration wins over the stylesheet. Preserve it for
    // the Original option. Only touch the in-memory publication document.
    originals = new Map()
    for (const el of doc.querySelectorAll('[style]')) {
        if (!el.matches('body,' + textNodes) || el.style.getPropertyPriority('font-family') !== 'important') continue
        originals.set(el, el.style.getPropertyValue('font-family'))
        el.style.setProperty('font-family', family, 'important')
    }
    if (originals.size) inlineFamilies.set(doc, originals)
}
// The compact face is derived from the exact corresponding full face.
// Only the two shipped fonts are eligible. Custom fonts always use their own file.
function textFace(url) {
    const match = /^https:\/\/reader\.invalid\/typefaces\/Noto(Serif|Sans)CJKsc-Regular\.otf$/.exec(url)
    return match ? 'https://reader.invalid/typefaces/QuillLeafText' + match[1] + '-Regular.otf' : ''
}
function selectedFamily() {
    const base = ['', 'serif', 'sans-serif', 'monospace'][prefs.font] || ''
    const fonts = [textFace(prefs.fontUrl), prefs.fontUrl].filter(Boolean)
    return [...fonts.map(url => "'" + faceName(url) + "'"), base].filter(Boolean).join(', ')
}
const scrolling = () => prefs.scroll
const staticMode = () => !!prefs.fastPages && !scrolling() && !view.isFixedLayout &&
    CSS.supports('overflow', 'clip')
const signal = (invalidate = true) => {
    if (!ready) return
    cancelReflow()
    view.renderer.cancelPrepare?.()
    if (invalidate) navVersion++
    moved = true
    moveStartCfi = lastCfi
    restoredPercent = null
}
const PAPER = [
    ['#fafaf7', '#202a25'],
    ['#f2e6cd', '#463924'],
    ['#18201c', '#e3eae5'],
    ['#e3efe0', '#24352b'],
    ['#000000', '#e3eae5'],
]
const WEIGHTS = [400, 500, 600, 700]

// A page counts only after the engine has actually settled on another page.
// Blocked turns, boundary no-ops, selection locks and reflows never emit turned.
const performTurn = async (forward, trace) => {
    view.renderer.cancelPrepare?.()
    if (annotations.locked()) return false
    const barrier = barrierVersion
    // Only a startup resize is allowed to delay a turn. A replacement resize
    // inherits the same opening. Actual navigation and selection cancel it.
    if (reflow?.opening) {
        const opening = reflow.opening
        while (reflow?.opening === opening) await reflow.finished
        if (barrier !== barrierVersion || annotations.locked() || reflow || navigationBusy ||
            startupTarget?.location !== opening || !startupTargetValid(startupTarget)) return false
    }
    const version = navVersion
    // A late layout already displaced the restored page. Keep this turn in the
    // normal FIFO until that specific recovery finishes. Never replay a turn.
    const target = startupTarget
    if (target?.recovery && startupTargetValid(target)) {
        await target.recovery
        if (!startupTargetValid(target) || version !== navVersion || barrier !== barrierVersion ||
            annotations.locked() || reflow || navigationBusy || view.renderer.page !== target.page) return false
    }
    const before = lastCfi
    const epoch = layoutEpoch
    const currentGeneration = generation
    const wasReflow = !!reflow
    const wasScrolling = scrolling()
    signal(false)
    const from = lastSection
    const begin = trace ? performance.now() : 0
    if (trace) view.renderer.measureRange = true
    if (trace) {
        view.renderer.lastCacheHit = null
        view.renderer.lastPrepareMs = 0
        view.renderer.lastCacheGeneration = -1
        view.renderer.lastCommitMs = 0
        view.lastCfiMs = 0
        view.lastCfiPrepared = false
    }
    activeTurnTrace = trace ? trace.id : 0
    let result
    try { result = forward ? await view.next() : await view.prev() }
    finally { activeTurnTrace = 0 }
    const placed = trace ? performance.now() : 0
    if (trace) {
        trace.recovery = Math.round(begin - trace.run)
        trace.nav = Math.round(placed - begin)
        trace.range = Math.round(view.renderer.rangeMs ?? 0)
        trace.cache = view.renderer.lastCacheHit === null ? null : !!view.renderer.lastCacheHit
        trace.prepare = Math.round(view.renderer.lastPrepareMs ?? 0)
        trace.generation = view.renderer.lastCacheGeneration ?? -1
        trace.cfi = Math.round(view.lastCfiMs ?? 0)
        trace.cfiPrepared = !!view.lastCfiPrepared
        trace.commit = Math.round(view.renderer.lastCommitMs ?? 0)
    }
    // A committed same-section static page has no asynchronous scroll to settle.
    // Keep one frame boundary between queued turns, two on all other paths.
    if (staticMode() && from === lastSection && !wasReflow && !reflow)
        await new Promise(resolve => requestAnimationFrame(resolve))
    else await afterLayout()
    if (trace) trace.waitFrame = Math.round(performance.now() - placed)
    const after = lastCfi
    const changed = !wasScrolling && !scrolling() && !wasReflow && !reflow &&
        generation === currentGeneration && version === navVersion && barrier === barrierVersion &&
        epoch === layoutEpoch &&
        navigationBusy === 0 &&
        !annotations.locked() && !!after && !!before && after !== before
    if (changed) {
        // Only a committed user turn invalidates the startup target. A turn
        // discarded by a layout anchor leaves the target available so the
        // restored page can be reconciled after that layout settles.
        invalidateStartupTarget()
        if (trace) trace.changed = true
        send('turned', { changed: true, staticPage: staticMode(), trace, forward, cfi: after, chapterChanged: lastTurnChapter, picture: lastTurnPicture })
        return true
    }
    moved = false
    moveStartCfi = ''
    return result
}
let touchSequence = 0
const turn = (forward, keyId) => {
    const trace = prefs.turnTrace ? { id: keyId || --touchSequence, static: staticMode() } : null
    const queued = trace ? performance.now() : 0
    if (trace) send('turnBegin', trace)
    const run = async () => {
        if (trace) {
            trace.run = performance.now()
            trace.queue = Math.round(trace.run - queued)
        }
        try { return await performTurn(forward, trace) }
        catch (e) { moved = false; moveStartCfi = ''; throw e }
        finally {
            if (trace) {
                view.renderer.measureRange = false
                if (!trace.changed) send('turnSkipped', trace)
            }
        }
    }
    turnChain = turnChain.then(run, run)
    return turnChain
}
function invalidateStartupTarget() {
    startupTarget = null
    startupToken++
}
function startupTargetValid(target) {
    return startupTarget === target && ready && !scrolling() && !view.isFixedLayout &&
        !!target.cfi && !!view.renderer &&
        target.generation === generation && target.navVersion === navVersion
}
function scheduleStartupReconcile() {
    const target = startupTarget
    if (!target || target.recovery || target.attempts >= 2 || !startupTargetValid(target)) return
    if (view.renderer.page === target.page) return
    const token = ++startupToken
    target.recovery = (async () => {
        // Share one bounded recovery with turns that arrive before the next paint.
        while (target.attempts < 2) {
            await afterLayout()
            if (token !== startupToken || !startupTargetValid(target) ||
                view.renderer.page === target.page || annotations.locked()) return
            target.attempts++
            await view.goTo(target.cfi)
            await afterLayout()
            if (token !== startupToken || !startupTargetValid(target) ||
                view.renderer.page === target.page) return
        }
    })().catch(error => console.warn('SiwuStartup reconcile', error))
        .finally(() => { target.recovery = null })
}
function renderSignature(value) {
    return ['font', 'fontId', 'fontUrl', 'size', 'edge', 'topMargin', 'bottomMargin', 'space', 'height', 'bold', 'weight', 'vertical', 'scroll']
        .map(key => String(value[key]))
        .join('|')
}
function layoutSignature() {
    return ['viewport2', innerWidth, innerHeight, devicePixelRatio, renderSignature(prefs)].join('/')
}
function paint() {
    const r = view.renderer
    const { ink, tone, size, height, space, bold, vertical } = prefs
    const eink = !!prefs.eink
    const turnAnim = Number(prefs.turnAnim)
    const turnDuration = eink || (prefs.fastPages && !scrolling() && !view.isFixedLayout) ? 0 : turnAnim === 2 ? 240 : turnAnim === 1 ? 140 : 0
    const edge = Math.min(prefs.edge, innerWidth / 4)
    const [paper, text] = ink ? ['#fff', '#000'] : (PAPER[tone] || PAPER[0])
    const fontUrl = prefs.fontUrl || ''
    const fontFormat = prefs.fontFormat || 'truetype'
    const family = selectedFamily()
    for (const { doc } of r.getContents?.() ?? []) applyTextFace(doc, family)
    const weight = prefs.weight ?? (prefs.bold ? 3 : 0)
    const weightCss = WEIGHTS[weight] ?? (prefs.bold ? 700 : 400)
    document.body.style.background = paper
    // The bars can disappear while the chapter/font is still loading. Follow
    // the real WebView viewport instead of freezing that first innerHeight.
    view.style.cssText = 'display:block;position:fixed;inset:0;width:100%;height:100%'
    r.style.cssText = 'display:block;width:100%;height:100%'
    r.toggleAttribute('static-pages', staticMode())
    r.toggleAttribute('animated', turnDuration > 0)
    r.setAttribute('turn-duration', String(turnDuration))
    r.setAttribute('flow', scrolling() ? 'scrolled' : 'paginated')
    // Compose already reserved both physical top/bottom gutters. In paginated mode
    // half the horizontal inset comes from the grid and half from column padding.
    r.style.setProperty('--reader-side', edge + 'px')
    r.setAttribute('margin', '0px')
    r.setAttribute('gap', edge * 100 / (innerWidth + (scrolling() ? edge : 0)) + '%')
    r.setAttribute('max-column-count', innerWidth >= 840 ? '2' : '1')
    const fontRule = [textFace(fontUrl), fontUrl].filter(Boolean).map(url =>
        `@font-face{font-family:'${faceName(url)}';src:url("${url}") format("${fontFormat}");font-display:swap;}`
    ).join('\n')
    r.setStyles?.(`
        ${fontRule}
        ${staticMode() ? 'html,body { touch-action: manipulation; scroll-behavior:auto!important; }' : ''}
        :root,body { background:${paper}!important; color:${text}!important; font-size:${size}px!important;
            ${vertical ? 'writing-mode:vertical-rl!important;' : ''} }
        ${family ? ':root body, :root body :is(' + textNodes + ') {font-family:' + family + '!important;}' : ''}
        body,p,li,blockquote {
            ${family || weight ? 'font-weight:' + weightCss + '!important;' : ''}
            ${height > 10 ? 'line-height:' + Math.max(1.1, height / 10) + '!important;' : ''} }
        ${space ? 'p { margin-block-end:' + space / 10 + 'em!important; }' : ''}
        ${ink || tone === 2 || tone === 4 ? 'p,span,div,a,h1,h2,h3,rt {color:inherit!important;background-color:transparent!important;}' : ''}
        rt {font-size:0.55em}
        img,svg {object-fit:contain; ${ink ? 'filter:grayscale(1);' : ''}}
        a {text-decoration:underline}
    `)
    r.render?.()
    annotations.redraw()
}
// Wait for the face used in the actual chapter. A second FontFace probe in
// the outer window allocates another full CJK font without verifying the text.
async function waitDocumentFonts() {
    const url = prefs.fontUrl
    if (!url) return
    const family = faceName(textFace(url) || url)
    const docs = view.renderer.getContents().map(item => item.doc).filter(doc => doc?.fonts)
    if (!docs.length) return
    await Promise.race([
        Promise.all(docs.map(async doc => {
            try {
                const loaded = await doc.fonts.load('16px ' + family, '山川异域')
                await doc.fonts.ready
                if (prefs.fontUrl !== url || !doc.defaultView) return
                if (!loaded.some(face => face.status === 'loaded')) throw new Error('face unavailable')
                console.log('SiwuFont document ready ' + family)
            } catch {
                if (prefs.fontUrl === url) console.log('SiwuFont document fallback ' + family)
            }
        })),
        new Promise(resolve => setTimeout(resolve, 3500)),
    ])
}
function toc(items, depth = 0) {
    return (items ?? []).flatMap(x => [...(x.href ? [{ name: '　'.repeat(depth) + x.label, href: x.href }] : []), ...toc(x.subitems, depth + 1)])
}
function buildChapters() {
    let items = (view.book.toc ?? []).filter(item => item.href)
    if (items.length < 2) items = toc(view.book.toc).filter(item => item.href)
    const mapped = []
    for (const item of items) {
        try {
            const resolved = view.resolveNavigation(item.href)
            if (typeof resolved?.index === 'number') mapped.push({ href: item.href, index: resolved.index, label: item.label || '' })
        } catch (e) {}
    }
    mapped.sort((a, b) => a.index - b.index)
    chapters = mapped.filter((item, index) => index === 0 || item.index !== mapped[index - 1].index)
}
function chapterAt(section) {
    let index = -1
    for (let i = 0; i < chapters.length; i++) {
        if (chapters[i].index <= section) index = i
        else break
    }
    return index
}
function tap(x, y) {
    if (annotations.locked()) { annotations.clear(); return }
    if (prefs.oneHand && y < 0.38) {
        send('bar', true)
        return
    }
    if (x < prefs.zone / 100) turn(prefs.reverse)
    else if (x > 1 - prefs.zone / 100) turn(!prefs.reverse)
    else send('bar', true)
}
// Android can move focus to the first footnote when leaving touch mode.
// Cancel only incidental link focus during a native page-key command. Keep
// normal Tab traversal, link activation and selection available otherwise.
let pageKeys = 0
// A real Tab/pointer focus may reveal its link. Leaving Android touch mode for
// a page key can focus the first footnote before that key reaches JS; in
// static columns that incidental focus must not move the committed page.
let focusReveal = false
function allowFocusReveal() {
    focusReveal = true
    setTimeout(() => { focusReveal = false }, 0)
}
document.addEventListener('keydown', e => { if (e.key === 'Tab') allowFocusReveal() }, true)
function releaseLink(element) {
    if (!element?.matches?.('a[href]')) return
    element.blur()
    view.renderer.restorePageAfterLinkFocus?.()
}
function keyFocus(doc) {
    for (const link of doc.querySelectorAll('a[href]')) {
        if (prefs.keys && !link.hasAttribute('tabindex')) {
            link.tabIndex = -1
            link.dataset.siwuKey = '1'
        } else if (!prefs.keys && link.dataset.siwuKey) {
            link.removeAttribute('tabindex')
            delete link.dataset.siwuKey
        }
    }
}
function gestures(doc, index) {
    keyFocus(doc)
    doc.addEventListener('keydown', e => { if (e.key === 'Tab') allowFocusReveal() }, true)
    doc.addEventListener('pointerdown', e => {
        if (e.target.closest?.('a[href]')) allowFocusReveal()
    }, true)
    doc.addEventListener('focusin', e => {
        if (pageKeys) { releaseLink(e.target); return }
        if (staticMode() && e.target.matches?.('a[href]')) {
            if (!focusReveal) { e.stopImmediatePropagation(); return }
            focusReveal = false
        }
    }, true)
    let start, swiped = false

    doc.addEventListener('touchstart', e => {
        start = e.changedTouches[0]
        swiped = false
    }, true)
    doc.addEventListener('touchmove', e => {
        if (!start || annotations.locked()) return
        if (Math.abs(e.touches[0].screenX - start.screenX) > 9 || Math.abs(e.touches[0].screenY - start.screenY) > 9) {
            swiped = true
            signal()
        }
        if ((prefs.eink || staticMode()) && !scrolling()) { e.stopImmediatePropagation(); if (swiped) e.preventDefault() }
    }, { capture: true, passive: false })
    doc.addEventListener('touchend', e => {
        if ((!prefs.eink && !staticMode()) || scrolling()) return
        e.stopImmediatePropagation()
        if (!start || !swiped) return
        const dx = e.changedTouches[0].screenX - start.screenX
        const dy = e.changedTouches[0].screenY - start.screenY
        if (Math.max(Math.abs(dx), Math.abs(dy)) > 35) turn((Math.abs(dx) > Math.abs(dy) ? dx : dy) < 0)
    }, true)
    doc.addEventListener('click', e => {
        if (e.target.closest('a')) { signal(); return }
        if (swiped || !doc.getSelection().isCollapsed) return
        const frame = doc.defaultView.frameElement.getBoundingClientRect()
        tap((e.clientX + frame.left) / innerWidth, (e.clientY + frame.top) / innerHeight)
    })
}
view.addEventListener('click', e => { if (ready) tap(e.clientX / innerWidth, e.clientY / innerHeight) })
view.addEventListener('load', e => {
    applyTextFace(e.detail.doc, selectedFamily())
    annotations.attach(e.detail.doc, e.detail.index)
    gestures(e.detail.doc, e.detail.index)
})
view.addEventListener('external-link', e => e.preventDefault())
view.addEventListener('relocate', ({ detail: d }) => {
    const r = view.renderer
    // Re-render/re-anchor and selection relocations are not user page turns,
    // but they still move the visible location and must update it without saving.
    const passive = d.reason === 'anchor' || d.reason === 'selection'
    // Only a relocation that actually changes the visible location can
    // invalidate an in-flight turn; same-location re-anchors are normal load work.
    if (d.reason === 'anchor' && d.cfi !== lastCfi) layoutEpoch++
    if (passive) {
        moved = false
        moveStartCfi = ''
    }
    const fixed = view.isFixedLayout === true
    const paginated = !scrolling() && !fixed
    const pageCount = d.pages ?? r.pages
    const pageNumber = d.page ?? r.page
    const textPages = paginated && pageCount > 2 ? pageCount - 2 : 0
    const onRealPage = fixed || scrolling() ||
        (textPages > 0 && pageNumber >= 1 && pageNumber <= textPages && !!d.range)
    if (!onRealPage) {
        if (passive && ready) scheduleStartupReconcile()
        return
    }
    const actualPercent = Math.max(0, Math.min(100, 100 * (d.fraction ?? 0)))
    const pos = { cfi: d.cfi, href: d.pageItem?.href ?? d.tocItem?.href ?? '', percentage: passive ? actualPercent : (restoredPercent ?? actualPercent) }

    const page = paginated && textPages > 0 ? pageNumber + ' / ' + textPages : ''
    const name = d.tocItem?.label || '第 ' + ((d.section?.current ?? 0) + 1) + ' 章'
    const samePageTurn = !!moveStartCfi && d.cfi === moveStartCfi
    lastCfi = d.cfi
    const save = !passive && ready && !reflow && !annotations.locked() && moved && !!d.cfi && d.cfi !== lastSave && onRealPage && !samePageTurn
    if (save) stableCfi = lastSave = d.cfi
    else if (passive) stableCfi = d.cfi
    const signature = layoutSignature()
    const section = d.section?.current ?? lastSection ?? 0
    lastSection = section
    const chapterIndex = chapterAt(section)
    const hasPrev = chapterIndex > 0
    const hasNext = chapterIndex >= 0 && chapterIndex < chapters.length - 1
    const chapterChanged = previousSection != null && section !== previousSection
    previousSection = section
    const picture = save && prefs.eink && prefs.scanPictures !== false && view.renderer.getContents().some(({ doc }) => {
        const frame = doc.defaultView.frameElement.getBoundingClientRect()
        return [...doc.images].some(img => {
            const rect = img.getBoundingClientRect()
            return rect.width * rect.height > 12000 && rect.right + frame.left > 0 && rect.left + frame.left < innerWidth &&
                rect.bottom + frame.top > 0 && rect.top + frame.top < innerHeight
        })
    })
    if (!passive) {
        lastTurnChapter = chapterChanged
        lastTurnPicture = picture
    }
    send('place', { ...pos, page, name, save, signature, section, chapterChanged, picture, hasPrev, hasNext },
        { staticPage: staticMode(), traceId: activeTurnTrace })
    if (passive) {
        if (ready) scheduleStartupReconcile()
        return
    }
    if (save && !scrolling()) moved = false
})
window.addEventListener("error", e => console.error(e.message, e.error?.stack))
const afterLayout = () => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)))
async function start({ config, location, bookmarks, session, measure }) {
    prefs = config
    annotations.init(session,bookmarks)
    const blob = await (await fetch('/book.epub')).blob()
    if (measure) send('measure', 1)
    await view.open(new File([blob], 'book.epub', { type: 'application/epub+zip' }))

    if (measure) send('measure', 2)
    send('toc', toc(view.book.toc))
    buildChapters()
    paint()
    if (location.cfi && location.cfi.startsWith('epubcfi(')) {
        restoredPercent = location.percentage
        await view.goTo(location.cfi)
        if (!lastCfi) restoredPercent = null
    }
    if (!lastCfi) {
        if (location.percentage > 0) await view.goToFraction(Math.min(.999999, location.percentage / 100))
        else await view.init({ showTextStart: false })
    }
    if (measure) send('measure', 3)
    await waitDocumentFonts()
    if (measure) send('measure', 4)
    await afterLayout()
    if (!view.isFixedLayout) {
        // A ResizeObserver may fire during boot, before normal resize handling
        // is enabled. Measure final columns before publishing the visible page.
        const logical = lastCfi && location.cfi?.startsWith('epubcfi(') ? location.cfi : lastCfi
        view.renderer.render()
        if (logical) await view.goTo(logical)
    }
    await restoreLocalPage(location)
    stableCfi = lastSave = lastCfi
    ready = true
    retainOpening(location)
    send('ready', true)
}
// Android may expose a shorter viewport before the system bars retract.
// Preserve the persisted CFI, not the first character of that transient page.
function retainOpening(location) {
    startupToken++
    startupTarget = {
        generation, navVersion, epoch: layoutEpoch, location,
        cfi: lastCfi || location.cfi || '', page: view.renderer?.page ?? 0,
        attempts: 0, recovery: null,
    }
}
async function restoreLocalPage(location, current = generation) {
    if (scrolling() || view.isFixedLayout || !location.page ||
        location.signature !== layoutSignature()) return
    const [target, count] = location.page.split(' / ').map(Number)
    const r = view.renderer
    const version = navVersion
    await afterLayout()
    if (current !== generation || version !== navVersion ||
        location.signature !== layoutSignature() || annotations.locked()) return
    if (count === r.pages - 2 && target > 0 && target <= count &&
        Math.abs(target - r.page) <= 2 && target !== r.page)
        await r.scrollToAnchor((target - 1) / Math.max(1, count - 1))
}
function cancelReflow() {
    if (!reflow) return
    clearTimeout(reflow.timer)
    reflow.resolve?.()
    generation++
    reflow = null
}
function scheduleReflow(anchor, resize = false) {
    const opening = resize && !annotations.locked()
        ? reflow?.opening ?? (startupTarget && startupTargetValid(startupTarget)
            ? startupTarget.location : null) : null
    if (opening?.cfi?.startsWith('epubcfi(')) anchor = opening.cfi
    annotations.clear()
    moved = false
    const current = ++generation
    navVersion++
    clearTimeout(reflow?.timer)
    reflow?.resolve?.()
    const pending = reflow = { anchor, opening }
    if (opening) pending.finished = new Promise(resolve => { pending.resolve = resolve })
    pending.timer = setTimeout(async () => {
        if (current !== generation) return
        try {
            await waitDocumentFonts()
            if (current !== generation) return
            await afterLayout()
            if (current !== generation) return
            if (!view.isFixedLayout) view.renderer.render()
            if (anchor) await view.goTo(anchor)
            if (current !== generation) return
            if (opening) {
                await restoreLocalPage(opening, current)
                if (current !== generation || annotations.locked()) return
                stableCfi = lastSave = lastCfi
                retainOpening(opening)
            }
        } finally {
            if (current === generation) { reflow = null; moved = false }
            pending.resolve?.()
        }
    }, opening && opening.signature === layoutSignature() ? 0 : 85)
}
async function command(type, arg) {
    if (type === 'start') return start(arg)
    if (!ready) return
    if (type === 'config') {
        const needsReflow = prefs.fastPages !== arg.fastPages || renderSignature(prefs) !== renderSignature(arg)
        const needsPaint = needsReflow || prefs.tone !== arg.tone || prefs.ink !== arg.ink ||
            prefs.eink !== arg.eink || prefs.turnAnim !== arg.turnAnim
        if (!needsPaint) {
            prefs = arg
            return
        }
        if (!needsReflow) {
            prefs = arg
            paint()
            return
        }
        const anchor = stableCfi || lastCfi
        prefs = arg
        for (const { doc } of view.renderer.getContents()) keyFocus(doc)
        scheduleReflow(anchor)
        paint()
        return
    }
    if (['turn','jump','fraction','chapter'].includes(type)) annotations.block(false)
    if (type === 'turn') {
        pageKeys++
        try {
            for (const { doc } of view.renderer.getContents()) releaseLink(doc.activeElement)
            if (typeof arg === "boolean") await turn(arg)
            else await turn(arg.forward, arg.id)
        } finally { pageKeys-- }
    }
    if (type === 'jump') {
        annotations.clear()
        navigationBusy++
        try { signal(); await view.goTo(arg) } finally { navigationBusy-- }
    }
    if (type === 'fraction') {
        navigationBusy++
        try { signal(); await view.goToFraction(Math.min(.999999, arg)) } finally { navigationBusy-- }
    }
    if (type === 'chapter') {
        const current = chapterAt(lastSection ?? 0)
        const target = chapters[current + (arg ? 1 : -1)]
        if (target) {
            navigationBusy++
            try { signal(); await view.goTo(target.href) } finally { navigationBusy-- }
        }
    }
    if (type === 'marks') return annotations.update(arg)
    if (type === 'clearSelection') { barrierVersion++; return annotations.clear() }
    if (type === 'panel') { barrierVersion++; return annotations.block(arg) }
    if (type === 'search') {
        const found = []
        for await (const group of view.search({ query: arg, drawOptions: { color: prefs.ink ? 'black' : '#48785e', width: 2 } })) {
            for (const item of group.subitems ?? []) {
                const { pre, match, post } = item.excerpt
                found.push({ name: pre.slice(-12) + match + post.slice(0, 24), href: item.cfi })
                if (found.length >= 100) break
            }
            if (found.length >= 100) break
        }
        send('results', found)
    }
}
window.addEventListener('resize', () => {
    if (!ready) return
    const anchor = stableCfi || lastCfi
    scheduleReflow(anchor, true)
    paint()
})
window.reader = (type, arg) => command(type, arg).catch(error => { console.error(String(error), error.stack); send('error', type) })
send('boot', true)
