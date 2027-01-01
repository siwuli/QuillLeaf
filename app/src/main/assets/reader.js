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
let stableCfi = "", committedCfi = "", committedSection = null, generation = 0
// A navigation that is no longer the newest explicit intent becomes stale. Its
// underlying engine call may still settle, but it must never publish progress.
let navVersion = 0, barrierVersion = 0
// A non-user layout relocation invalidates in-flight page turns, and the
// logical startup location is reconciled after delayed layout settles.
let layoutEpoch = 0, startupTarget = null, startupToken = 0
let lastCfi = '', lastSave = '', moveStartCfi = '', reflow, bookSource = null
let activeTurnTrace = 0
let visiblePlace = null, visibleReal = false
// The navigation coordinator owns every location-changing operation. Only one
// engine call runs at a time; explicit seeks coalesce to the newest request.
const NAV_TURN_TIMEOUT = 1800
const NAV_SEEK_TIMEOUT = 2600
const NAV_RECOVER_TIMEOUT = 9000
const nav = {
    active: null, turns: [], pendingSeek: null, pendingScroll: null, nextSeq: 0,
    running: false, recovering: false, recovery: null, fatal: false, lastRecovery: '',
}
const SCROLL_SETTLE_MS = 360
let scrollIntent = null, scrollClock = 0, watchedRenderer = null
let traceClock = 0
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
    if (invalidate) {
        navVersion++
        if (nav.active) {
            nav.active.stale = true
            cancelTurnAnimation()
        }
        invalidateStartupTarget()
    }
    moved = false
    moveStartCfi = ''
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
const COVER_MS = 180
const SLIDE_MS = 240
const reducedMotionQuery = window.matchMedia?.('(prefers-reduced-motion: reduce)')
function effectiveAnimation() {
    // Stored mode is preserved; E Ink, static pages, scroll mode, fixed layout
    // and reduced-motion requests use a real instant cut instead.
    if (scrolling() || prefs.eink || prefs.reduceMotion || reducedMotionQuery?.matches ||
        (prefs.fastPages && !view.isFixedLayout) || view.isFixedLayout)
        return { mode: 'none', duration: 0 }
    const chosen = Number(prefs.turnAnim)
    if (chosen === 1) return { mode: 'cover', duration: COVER_MS }
    if (chosen === 2) return { mode: 'slide', duration: SLIDE_MS }
    return { mode: 'none', duration: 0 }
}
function applyAnimationAttributes() {
    const renderer = view?.renderer
    if (!renderer) return
    const animation = effectiveAnimation()
    renderer.toggleAttribute('animated', animation.duration > 0)
    renderer.setAttribute('turn-mode', animation.mode)
    renderer.setAttribute('turn-duration', String(animation.duration))
}

const sleep = ms => new Promise(resolve => setTimeout(resolve, ms))
const withTimeout = (promise, ms, label) => {
    let timer
    return Promise.race([
        Promise.resolve(promise).then(value => ({ value }), error => ({ error })),
        new Promise(resolve => { timer = setTimeout(() => resolve({ timeout: true }), ms) }),
    ]).then(result => {
        clearTimeout(timer)
        if (result.timeout) throw new Error(label + ' timeout')
        if (result.error) throw result.error
        return result.value
    })
}
function cancelTurnAnimation() {
    try { view.renderer?.cancelTurnAnimation?.() } catch {}
}
function opLive(op) {
    return nav.active === op && !op.stale && !op.timedOut
}
function navState() {
    return {
        active: nav.active ? { kind: nav.active.kind, id: nav.active.id ?? null, seek: nav.active.seekType ?? null } : null,
        queuedTurns: nav.turns.length,
        pendingSeek: nav.pendingSeek ? { kind: nav.pendingSeek.seekType, id: nav.pendingSeek.id ?? null } : null,
        pendingScroll: nav.pendingScroll ? { kind: 'scroll' } : null,
        running: nav.running, recovering: nav.recovering, fatal: nav.fatal,
        committedCfi, lastCfi, lastSection, version: navVersion, barrier: barrierVersion,
        lastRecovery: nav.lastRecovery,
    }
}
window.readerNavState = navState
function traceSkipped(op) {
    if (!op.trace || op.traceClosed) return
    op.traceClosed = true
    view.renderer.measureRange = false
    send('turnSkipped', op.trace)
}
function settlePromise(op) {
    let resolve
    op.promise = new Promise(done => { resolve = done })
    op.resolve = resolve
    return op.promise
}
function dropQueuedTurns() {
    const dropped = nav.turns.splice(0)
    for (const op of dropped) {
        op.stale = true
        traceSkipped(op)
        op.resolve(false)
    }
}
function staleActiveForExplicit(reason) {
    if (!nav.active) return
    nav.active.stale = true
    if (nav.active.kind === 'seek') reportSeekResult(nav.active, false, 'superseded')
    cancelTurnAnimation()
}
function reportSeekResult(op, ok, reason, extra = {}) {
    if (op.id == null || op.reported) return
    op.reported = true
    send('navResult', { id: op.id, ok, kind: op.seekType, reason: reason || '', ...extra })
}
function selectionActive() {
    for (const { doc } of view.renderer?.getContents?.() ?? []) {
        const sel = doc?.getSelection?.()
        if (sel && !sel.isCollapsed && sel.toString().trim()) return true
    }
    return false
}
function canTrackUserScroll() {
    return ready && scrolling() && !view.isFixedLayout && !annotations.locked() && !selectionActive()
}
function cancelPendingScroll() {
    if (!nav.pendingScroll) return
    nav.pendingScroll.stale = true
    nav.pendingScroll = null
}
function cancelScrollTracking() {
    if (scrollIntent) {
        clearTimeout(scrollIntent.timer)
        scrollIntent = null
    }
    cancelPendingScroll()
}
function scheduleScrollSettle(intent, delay = SCROLL_SETTLE_MS) {
    if (!intent) return
    clearTimeout(intent.timer)
    intent.timer = setTimeout(() => {
        if (intent !== scrollIntent) return
        // A finger still resting on a free-scrolling document has not finished
        // the gesture. Wheel input has no end event, so its quiet period ends it.
        if (intent.kind === 'touch' && intent.active) return
        if (intent.active) intent.active = false
        settleScrollIntent(intent.token)
    }, delay)
}
function beginScrollIntent(event, kind) {
    if (event?.isTrusted !== true || !canTrackUserScroll()) return null
    let intent = scrollIntent
    if (!intent || !intent.active || intent.kind !== kind ||
        intent.version !== navVersion || intent.generation !== generation || intent.epoch !== layoutEpoch) {
        cancelScrollTracking()
        intent = {
            token: ++scrollClock, kind, version: navVersion, generation, epoch: layoutEpoch,
            lastAt: performance.now(), active: true, seen: false, timer: 0,
            startedCfi: committedCfi,
        }
        scrollIntent = intent
    }
    view.renderer.beginUserScroll?.()
    intent.lastAt = performance.now()
    scheduleScrollSettle(intent)
    return intent
}
function endScrollIntent(kind) {
    const intent = scrollIntent
    if (!intent || intent.kind !== kind || !intent.active) return
    intent.active = false
    intent.lastAt = performance.now()
    scheduleScrollSettle(intent)
}
function noteScrollRelocate() {
    const intent = scrollIntent
    if (!intent || !canTrackUserScroll() || intent.version !== navVersion ||
        intent.generation !== generation || intent.epoch !== layoutEpoch) return
    intent.seen = true
    // The paginator reports a settled free scroll 250 ms after the last scroll
    // event. Commit only that visible place, through the same coordinator.
    if (intent.kind !== 'touch' || !intent.active) scheduleScrollSettle(intent, 80)
}
function settleScrollIntent(token) {
    const intent = scrollIntent
    if (!intent || intent.token !== token) return
    if (intent.version !== navVersion || intent.generation !== generation || intent.epoch !== layoutEpoch) {
        cancelScrollTracking()
        return
    }
    if (!intent.seen || !canTrackUserScroll() || !visibleReal || !visiblePlace?.cfi ||
        visiblePlace.cfi === committedCfi) return
    cancelPendingScroll()
    const op = {
        kind: 'scroll', id: null, token, version: intent.version,
        generation: intent.generation, epoch: intent.epoch, seq: ++nav.nextSeq,
        stale: false, timedOut: false, reported: true,
    }
    settlePromise(op)
    nav.pendingScroll = op
    pumpNav()
}
function onRendererScroll() {
    const intent = scrollIntent
    if (!intent || !canTrackUserScroll() || intent.version !== navVersion ||
        intent.generation !== generation || intent.epoch !== layoutEpoch) return
    intent.lastAt = performance.now()
    scheduleScrollSettle(intent)
}
function watchRendererScroll() {
    const renderer = view.renderer
    if (!renderer || renderer === watchedRenderer) return
    watchedRenderer = renderer
    renderer.addEventListener('scroll', onRendererScroll, { passive: true })
}
function enqueueTurn(forward, keyId) {
    cancelScrollTracking()
    const trace = prefs.turnTrace ? { id: keyId || --traceClock, static: staticMode() } : null
    const op = {
        kind: 'turn', forward, trace, seq: ++nav.nextSeq, stale: false, timedOut: false,
        // A turn that is only waiting for a layout must survive the layout it is
        // waiting for. Only engine work that already began becomes stale.
        started: false,
        traceClosed: false, queuedAt: trace ? performance.now() : 0,
    }
    if (trace) send('turnBegin', trace)
    settlePromise(op)
    if (nav.fatal) {
        op.stale = true
        traceSkipped(op)
        op.resolve(false)
        return op.promise
    }
    nav.turns.push(op)
    pumpNav()
    return op.promise
}
function requestNavigation(seekType, arg, id) {
    cancelScrollTracking()
    const op = {
        kind: 'seek', seekType, arg, id: id == null ? null : Number(id),
        seq: ++nav.nextSeq, stale: false, timedOut: false, reported: false,
    }
    settlePromise(op)
    if (!ready || nav.fatal) {
        reportSeekResult(op, false, 'not-ready')
        op.resolve(false)
        return op.promise
    }
    navVersion++
    staleActiveForExplicit(seekType)
    dropQueuedTurns()
    if (nav.pendingSeek) {
        const previous = nav.pendingSeek
        nav.pendingSeek = null
        previous.stale = true
        reportSeekResult(previous, false, 'superseded')
        previous.resolve(false)
    }
    if (seekType === 'jump' || seekType === 'fraction' || seekType === 'chapter') annotations.block(false)
    if (seekType === 'jump') annotations.clear()
    nav.pendingSeek = op
    pumpNav()
    return op.promise
}
async function waitUntil(predicate, op, timeout = NAV_TURN_TIMEOUT) {
    const begin = performance.now()
    while (!predicate()) {
        if (op && (op.stale || op.timedOut)) return false
        if (performance.now() - begin > timeout) throw new Error('navigation wait timeout')
        await sleep(12)
    }
    return true
}
async function pumpNav() {
    if (nav.running) return
    nav.running = true
    try {
        while (true) {
            if (!ready || nav.fatal) {
                dropQueuedTurns()
                if (nav.pendingSeek) {
                    const pending = nav.pendingSeek
                    nav.pendingSeek = null
                    reportSeekResult(pending, false, nav.fatal ? 'fatal' : 'not-ready')
                    pending.resolve(false)
                }
                break
            }
            let op = null
            if (nav.pendingSeek) {
                op = nav.pendingSeek
                nav.pendingSeek = null
            } else if (nav.pendingScroll) {
                op = nav.pendingScroll
                nav.pendingScroll = null
            } else if (nav.turns.length) {
                if (nav.pendingSeek) continue
                op = nav.turns.shift()
            } else break
            nav.active = op
            if (op.stale) {
                nav.active = null
                if (op.kind === 'turn') {
                    traceSkipped(op)
                    op.resolve(false)
                } else {
                    if (op.kind === 'seek' && !op.reported) reportSeekResult(op, false, 'superseded')
                    op.resolve(false)
                }
                continue
            }
            let result = false, failure = null, timedOut = false
            const timeout = op.kind === 'turn' ? NAV_TURN_TIMEOUT : NAV_SEEK_TIMEOUT
            const work = Promise.resolve().then(() =>
                op.kind === 'turn' ? runTurn(op) : op.kind === 'scroll' ? runScroll(op) : runSeek(op))
            try {
                result = !!(await withTimeout(work, timeout, 'navigation'))
            } catch (error) {
                failure = error
                timedOut = error?.message === 'navigation timeout'
            }
            if (timedOut) {
                op.timedOut = true
                op.stale = true
            }
            nav.active = null
            if (failure && op.kind !== 'scroll') {
                await recoverReader((op.kind === 'turn' ? 'turn' : 'seek') + ':' + (timedOut ? 'timeout' : 'error'), op)
            }
            if (op.kind === 'turn') {
                if (!result) traceSkipped(op)
                op.resolve(!!result)
            } else if (op.kind === 'scroll') {
                op.resolve(!!result)
            } else {
                if (!result && !op.reported) {
                    const reason = nav.fatal ? 'fatal' :
                        failure ? (timedOut ? 'timeout' : 'error') : op.stale ? 'superseded' : 'failed'
                    reportSeekResult(op, false, reason)
                }
                op.resolve(!!result)
            }
            if (nav.fatal) {
                dropQueuedTurns()
                break
            }
        }
    } finally {
        nav.running = false
        if (ready && !nav.fatal && (nav.pendingSeek || nav.turns.length)) queueMicrotask(() => { pumpNav() })
    }
}
const turn = (forward, keyId) => enqueueTurn(forward, keyId)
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
function visiblePicture() {
    if (!prefs.eink || prefs.scanPictures === false) return false
    return view.renderer.getContents().some(({ doc }) => {
        const frame = doc.defaultView.frameElement.getBoundingClientRect()
        return [...doc.images].some(img => {
            const rect = img.getBoundingClientRect()
            return rect.width * rect.height > 12000 && rect.right + frame.left > 0 && rect.left + frame.left < innerWidth &&
                rect.bottom + frame.top > 0 && rect.top + frame.top < innerHeight
        })
    })
}
// A saving place is emitted here, after a real location is visible and the
// operation is still current. Relocation events never persist by themselves.
function commitPosition(meta = {}) {
    if (!visiblePlace || !visiblePlace.cfi || !ready) return false
    const place = { ...visiblePlace, save: true }
    if (meta.chapterChanged !== undefined) place.chapterChanged = !!meta.chapterChanged
    if (meta.picture !== undefined) place.picture = !!meta.picture
    else place.picture = false
    place.navKind = meta.navKind || ''
    if (meta.navId != null) place.navId = meta.navId
    const extra = { staticPage: staticMode() }
    if (meta.traceId != null) extra.traceId = meta.traceId
    committedCfi = place.cfi
    committedSection = visiblePlace.section ?? null
    stableCfi = place.cfi
    lastSave = place.cfi
    send('place', place, extra)
    return true
}
async function restoreCommittedPosition(reason) {
    const anchor = committedCfi
    if (!anchor) return false
    if (lastCfi === anchor && visiblePlace?.cfi === anchor) return true
    try {
        const restored = await withTimeout(view.goTo(anchor), NAV_SEEK_TIMEOUT, 'rollback')
        await afterLayout()
        if (!restored || !ready || !visibleReal || !visiblePlace?.cfi || visiblePlace.cfi !== anchor)
            return await recoverReader(reason, null)
        lastCfi = anchor
        stableCfi = anchor
        return true
    } catch (error) {
        console.warn('SiwuRollback', error)
        return await recoverReader(reason, null)
    }
}
function runScroll(op) {
    if (!opLive(op) || !ready || !canTrackUserScroll()) return false
    if (op.version !== navVersion || op.generation !== generation || op.epoch !== layoutEpoch) return false
    const intent = scrollIntent
    if (!intent || intent.token !== op.token || !intent.seen ||
        (intent.kind === 'touch' && intent.active)) return false
    if (!visibleReal || !visiblePlace?.cfi || visiblePlace.cfi === committedCfi) return false
    // Free scrolling is progress, never a paginated turn: no `turned` event,
    // no E Ink completed-turn counter and no refresh scheduling.
    return commitPosition({
        navKind: 'scroll',
        chapterChanged: committedSection != null && visiblePlace.section !== committedSection,
    })
}
async function runTurn(op) {
    const trace = op.trace
    const beginRun = performance.now()
    if (trace) {
        trace.run = beginRun
        trace.queue = Math.round(beginRun - op.queuedAt)
    }
    try {
        if (!opLive(op) || !ready || annotations.locked()) return false
        // Resize/config relayout is part of the serialized pipeline. A turn
        // never races a pending reflow, and a user seek cancels it explicitly.
        await waitUntil(() => !reflow, op, NAV_TURN_TIMEOUT)
        if (!opLive(op) || !ready || annotations.locked()) return false
        const target = startupTarget
        if (target?.recovery && startupTargetValid(target)) {
            await Promise.race([target.recovery, sleep(NAV_TURN_TIMEOUT)])
            if (!opLive(op) || !ready || annotations.locked() || reflow || target.recovery) return false
            if (startupTargetValid(target) && view.renderer.page !== target.page) return false
        }
        if (!opLive(op) || !ready || annotations.locked()) return false
        const barrier = barrierVersion, version = navVersion, epoch = layoutEpoch, currentGeneration = generation
        const before = lastCfi, fromSection = lastSection
        const wasScrolling = scrolling()
        const wasReflow = !!reflow
        view.renderer.cancelPrepare?.()
        const begin = trace ? performance.now() : 0
        if (trace) {
            trace.recovery = Math.round(begin - trace.run)
            view.renderer.measureRange = true
            view.renderer.lastCacheHit = null
            view.renderer.lastPrepareMs = 0
            view.renderer.lastCacheGeneration = -1
            view.renderer.lastCommitMs = 0
            view.lastCfiMs = 0
            view.lastCfiPrepared = false
        }
        activeTurnTrace = trace ? trace.id : 0
        op.started = true
        let result
        try { result = op.forward ? await view.next() : await view.prev() }
        finally { activeTurnTrace = 0 }
        const placed = trace ? performance.now() : 0
        if (trace) {
            trace.nav = Math.round(placed - begin)
            trace.range = Math.round(view.renderer.rangeMs ?? 0)
            trace.cache = view.renderer.lastCacheHit === null ? null : !!view.renderer.lastCacheHit
            trace.prepare = Math.round(view.renderer.lastPrepareMs ?? 0)
            trace.generation = view.renderer.lastCacheGeneration ?? -1
            trace.cfi = Math.round(view.lastCfiMs ?? 0)
            trace.cfiPrepared = !!view.lastCfiPrepared
            trace.commit = Math.round(view.renderer.lastCommitMs ?? 0)
        }
        if (staticMode() && fromSection === lastSection && !reflow)
            await new Promise(resolve => requestAnimationFrame(resolve))
        else await afterLayout()
        if (trace) trace.waitFrame = Math.round(performance.now() - placed)
        const after = lastCfi
        const valid = opLive(op) && ready && generation === currentGeneration &&
            version === navVersion && barrier === barrierVersion && epoch === layoutEpoch &&
            !reflow && !annotations.locked() && visibleReal && !!visiblePlace && !!after
        if (!valid) {
            // A panel, selection or newer explicit intent can invalidate a turn
            // after the engine has already moved. Never leave that uncommitted
            // page on screen. Layout/recovery owners restore their own anchor.
            const stableLayout = generation === currentGeneration && epoch === layoutEpoch && !reflow
            const displaced = !!lastCfi && lastCfi !== committedCfi && visiblePlace?.cfi !== committedCfi
            if (stableLayout && displaced && (op.stale || version !== navVersion ||
                barrier !== barrierVersion || annotations.locked() || !visibleReal)) {
                await restoreCommittedPosition('turn:stale')
            }
            return false
        }
        if (wasScrolling || wasReflow || scrolling()) {
            // Scroll/page-key movement is progress, but it is not a paginated
            // page turn and must not increment completed-turn E Ink counters.
            if (wasScrolling && scrolling() && after !== before) {
                commitPosition({
                    navKind: 'scroll', traceId: trace ? trace.id : null,
                    chapterChanged: visiblePlace.section !== fromSection,
                })
                return true
            }
            return false
        }
        if (!before || after === before) return false
        invalidateStartupTarget()
        const chapterChanged = visiblePlace.section !== fromSection
        const picture = visiblePicture()
        if (trace) trace.changed = true
        commitPosition({
            navKind: 'turn', traceId: trace ? trace.id : null,
            chapterChanged, picture,
        })
        send('turned', {
            changed: true, staticPage: staticMode(), trace, forward: op.forward,
            cfi: after, chapterChanged, picture,
        })
        return true
    } finally {
        if (trace) view.renderer.measureRange = false
    }
}
async function runSeek(op) {
    if (!opLive(op) || !ready) return false
    const seekGeneration = generation
    // Config/resize reflow may have been scheduled just before this seek.
    // Explicit navigation wins it, so cancel it and invalidate its waiters.
    cancelReflow()
    const pendingRecovery = startupTarget?.recovery
    if (pendingRecovery) await Promise.race([pendingRecovery, sleep(NAV_TURN_TIMEOUT)])
    if (!opLive(op) || !ready) return false
    annotations.block(false)
    view.renderer.cancelPrepare?.()
    restoredPercent = null
    const before = lastCfi, beforeSection = lastSection ?? visiblePlace?.section ?? 0
    let target
    if (op.seekType === 'jump' || op.seekType === 'link') target = op.arg
    else if (op.seekType === 'fraction') {
        const fraction = Number(op.arg)
        if (!Number.isFinite(fraction)) return false
        target = { fraction: Math.min(.999999, Math.max(0, fraction)) }
    } else if (op.seekType === 'chapter') {
        const current = chapterAt(lastSection ?? visiblePlace?.section ?? 0)
        const chapter = chapters[current + (op.arg ? 1 : -1)]
        if (!chapter) return false
        target = chapter.href
    } else return false
    let resolved
    try { resolved = view.resolveNavigation(target) } catch (error) { resolved = null }
    if (!resolved || typeof resolved.index !== 'number') return false
    const expectedSection = resolved.index
    if (!opLive(op)) return false
    let returned
    try { returned = await view.goTo(target) } catch (error) { throw error }
    if (generation !== seekGeneration) return false
    const rollback = async () => {
        await restoreCommittedPosition('seek:rollback')
        return false
    }
    if (!returned) return rollback()
    await afterLayout()
    if (generation !== seekGeneration) return false
    if (!opLive(op) || !ready) return rollback()
    if (!visibleReal || !visiblePlace || !lastCfi || visiblePlace.section !== expectedSection) return rollback()
    if (annotations.locked()) return rollback()
    if (!opLive(op)) return rollback()
    invalidateStartupTarget()
    const picture = visiblePicture()
    if (!commitPosition({
        navKind: op.seekType, navId: op.id, chapterChanged: visiblePlace.section !== beforeSection, picture,
    })) return rollback()
    reportSeekResult(op, true, '', {
        cfi: lastCfi, page: visiblePlace.page, percentage: visiblePlace.percentage,
        section: visiblePlace.section,
    })
    return true
}
async function recoverReader(reason, failedOp) {
    if (nav.recovery) return nav.recovery
    cancelScrollTracking()
    nav.recovering = true
    nav.recovery = (async () => {
        send('recovering', { reason, kind: failedOp?.kind || '', seekType: failedOp?.seekType || '' })
        const anchor = committedCfi || startupTarget?.cfi || (stableCfi && lastCfi) || ''
        ready = false
        moved = false
        moveStartCfi = ''
        try {
            cancelReflow()
            generation++
            navVersion++
            layoutEpoch++
            startupToken++
            startupTarget = null
            annotations.clear()
            view.close()
            if (!bookSource) throw new Error('missing book source')
            await withTimeout(view.open(bookSource), 6500, 'reopen')
            watchRendererScroll()
            buildChapters()
            send('toc', toc(view.book.toc))
            sendChapters()
            paint()
            if (anchor?.startsWith?.('epubcfi('))
                await withTimeout(view.goTo(anchor), NAV_SEEK_TIMEOUT, 'restore')
            else
                await withTimeout(view.init({ showTextStart: false }), NAV_SEEK_TIMEOUT, 'init')
            await withTimeout(waitDocumentFonts(), 3000, 'fonts')
            await afterLayout()
            if (!view.isFixedLayout) {
                const logical = lastCfi || anchor
                view.renderer.render()
                if (logical) await withTimeout(view.goTo(logical), NAV_SEEK_TIMEOUT, 'relayout')
            }
            await afterLayout()
            stableCfi = lastCfi || anchor
            lastSave = stableCfi
            if (!committedCfi) committedCfi = stableCfi
            committedSection = visiblePlace?.section ?? committedSection
            moved = false
            moveStartCfi = ''
            ready = true
            nav.lastRecovery = reason
            send('recovered', { reason, cfi: lastCfi, committed: committedCfi, page: visiblePlace?.page || '' })
            return true
        } catch (error) {
            console.error('SiwuRecover', error)
            nav.fatal = true
            ready = false
            send('navFatal', { reason, cfi: committedCfi, message: String(error) })
            return false
        } finally {
            nav.recovering = false
        }
    })()
    try { return await nav.recovery } finally { nav.recovery = null }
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
    applyAnimationAttributes()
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
        html,body { touch-action: manipulation; ${staticMode() ? 'scroll-behavior:auto!important;' : ''} }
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
function sendChapters() {
    // The renderer's fraction-to-section mapping is content-size based. Send
    // the same starts to the native slider so dragging previews the exact
    // chapter the eventual single commit will select, without any page jump.
    const fractions = view.getSectionFractions?.() ?? []
    const marks = []
    for (const chapter of chapters) {
        const fraction = Number(fractions[chapter.index] ?? 0)
        const name = chapter.label?.trim() || ('第 ' + (chapter.index + 1) + ' 章')
        if (marks.length && marks[marks.length - 1].fraction === fraction) {
            marks[marks.length - 1].name = name
        } else marks.push({ fraction, name })
    }
    send('chapters', marks)
}
function chapterAt(section) {
    let index = -1
    for (let i = 0; i < chapters.length; i++) {
        if (chapters[i].index <= section) index = i
        else break
    }
    return index
}
function handSetting() {
    if (prefs?.hand === 'left' || prefs?.hand === 'right') return prefs.hand
    // Existing rc6 preferences stored only the boolean. An enabled legacy
    // mode becomes the physical right-hand layout; disabled stays off.
    return prefs?.oneHand ? 'right' : 'off'
}
function tap(x, y) {
    if (annotations.locked()) { annotations.clear(); return }
    const zone = Math.min(40, Math.max(15, Number(prefs.zone) || 30)) / 100
    const hand = handSetting()
    if (hand !== 'off') {
        const px = x * innerWidth, py = y * innerHeight
        // A real 56px minimum target in the same-side bottom corner. The
        // remaining left/right reading area always advances; the center opens
        // the panel. This removes the old top-38% menu that forced two taps.
        const cornerW = Math.max(56, innerWidth * 0.14)
        const cornerH = Math.max(56, innerHeight * 0.11)
        const previous = py >= innerHeight - cornerH &&
            (hand === 'right' ? px >= innerWidth - cornerW : px <= cornerW)
        if (previous) { turn(false); return }
        if (x <= zone || x >= 1 - zone) { turn(true); return }
        send('bar', true)
        return
    }
    // Ordinary mode keeps the adjustable edge zones and the explicit reverse
    // switch. In an RTL publication the physical edges follow reading order.
    const leftForward = (view.book?.dir === 'rtl') !== !!prefs.reverse
    if (x < zone) turn(leftForward)
    else if (x > 1 - zone) turn(!leftForward)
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
    let start = null, swiped = false, tracking = false
    let scrollTouch = null
    const tracked = () => tracking && !!start && !annotations.locked() && !scrolling() && !view.isFixedLayout
    const finishTrack = () => { tracking = false; start = null; swiped = false }

    doc.addEventListener('touchstart', e => {
        const touch = e.changedTouches[0]
        finishTrack()
        scrollTouch = null
        if (touch && e.touches.length === 1 && e.isTrusted === true && canTrackUserScroll())
            scrollTouch = { x: touch.screenX, y: touch.screenY }
        if (!touch || e.touches.length !== 1 || annotations.locked() || scrolling() || view.isFixedLayout) return
        start = touch
        tracking = true
    }, { capture: true, passive: true })
    doc.addEventListener('touchmove', e => {
        if (scrollTouch && scrolling() && e.isTrusted === true) {
            if (e.touches.length !== 1) {
                scrollTouch = null
                endScrollIntent('touch')
            } else {
                const touch = e.touches[0]
                if (Math.abs(touch.screenX - scrollTouch.x) > 9 ||
                    Math.abs(touch.screenY - scrollTouch.y) > 9)
                    beginScrollIntent(e, 'touch')
            }
        }
        if (!tracked()) return
        if (e.touches.length !== 1) { finishTrack(); return }
        const touch = e.touches[0]
        if (Math.abs(touch.screenX - start.screenX) > 9 || Math.abs(touch.screenY - start.screenY) > 9) {
            if (!swiped) {
                swiped = true
                signal()
            }
        }
        // A single touch belongs to this gesture recognizer, never to the
        // paginator's private snap or to a synthesized second tap.
        e.stopImmediatePropagation()
        if (swiped) e.preventDefault()
    }, { capture: true, passive: false })
    doc.addEventListener('touchend', e => {
        if (scrollTouch) {
            scrollTouch = null
            endScrollIntent('touch')
        }
        if (!tracking) return
        const began = start, moved = swiped
        const touch = e.changedTouches[0]
        finishTrack()
        if (!began || !moved || !touch) return
        const dx = touch.screenX - began.screenX
        const dy = touch.screenY - began.screenY
        suppressClickUntil = performance.now() + 500
        e.stopImmediatePropagation()
        e.preventDefault()
        if (annotations.locked() || scrolling()) return
        if (Math.max(Math.abs(dx), Math.abs(dy)) > 35) {
            const rtl = view.book?.dir === 'rtl'
            const forward = Math.abs(dx) > Math.abs(dy) ? (rtl ? dx > 0 : dx < 0) : dy < 0
            turn(forward)
        }
    }, { capture: true, passive: false })
    doc.addEventListener('touchcancel', () => {
        if (scrollTouch) {
            scrollTouch = null
            endScrollIntent('touch')
        }
        finishTrack()
    }, true)
    doc.addEventListener('wheel', e => {
        if (e.isTrusted === true && canTrackUserScroll()) beginScrollIntent(e, 'wheel')
    }, { capture: true, passive: true })
    doc.addEventListener('click', e => {
        if (performance.now() < suppressClickUntil) {
            e.preventDefault()
            e.stopImmediatePropagation()
            return
        }
        // Library links navigate through the serialized link operation. They
        // are never a page-zone tap; a link click must not emit a turn.
        if (e.target.closest('a')) return
        if (swiped || !doc.getSelection().isCollapsed) return
        const frame = doc.defaultView.frameElement.getBoundingClientRect()
        tap((e.clientX + frame.left) / innerWidth, (e.clientY + frame.top) / innerHeight)
    })
}
let suppressClickUntil = 0
view.addEventListener('click', e => {
    if (ready && performance.now() >= suppressClickUntil) tap(e.clientX / innerWidth, e.clientY / innerHeight)
})
view.addEventListener('wheel', e => {
    if (e.isTrusted === true && canTrackUserScroll()) beginScrollIntent(e, 'wheel')
}, { capture: true, passive: true })
view.addEventListener('load', e => {
    applyTextFace(e.detail.doc, selectedFamily())
    annotations.attach(e.detail.doc, e.detail.index)
    gestures(e.detail.doc, e.detail.index)
})
view.addEventListener('external-link', e => e.preventDefault())
view.addEventListener('link', e => {
    // Foliate emits this before following the link inside its own renderer.
    // A cancelled event lets the navigation coordinator own the location.
    e.preventDefault()
    if (!ready || annotations.locked()) return
    requestNavigation('link', e.detail.href)
})
view.addEventListener('relocate', ({ detail: d }) => {
    // view.js already drops late events from a retired renderer generation.
    const r = view.renderer
    // Re-render/re-anchor and selection relocations are not user page turns,
    // but they still move the visible location and must update it without saving.
    const passive = d.reason === 'anchor' || d.reason === 'selection'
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
        visibleReal = false
        if (passive && ready) scheduleStartupReconcile()
        return
    }
    visibleReal = true
    const actualPercent = Math.max(0, Math.min(100, 100 * (d.fraction ?? 0)))
    const pos = { cfi: d.cfi, href: d.pageItem?.href ?? d.tocItem?.href ?? '', percentage: passive ? actualPercent : (restoredPercent ?? actualPercent) }

    const page = paginated && textPages > 0 ? pageNumber + ' / ' + textPages : ''
    const name = d.tocItem?.label || '第 ' + ((d.section?.current ?? 0) + 1) + ' 章'
    lastCfi = d.cfi
    if (passive) stableCfi = d.cfi
    const signature = layoutSignature()
    const section = d.section?.current ?? lastSection ?? 0
    lastSection = section
    const chapterIndex = chapterAt(section)
    const hasPrev = chapterIndex > 0
    const hasNext = chapterIndex >= 0 && chapterIndex < chapters.length - 1
    const chapterChanged = previousSection != null && section !== previousSection
    previousSection = section
    // Relocation only publishes the visible location. A saving place is
    // emitted once by the navigation coordinator after a successful settle.
    visiblePlace = {
        ...pos, page, name, save: false, signature, section, chapterChanged,
        picture: false, hasPrev, hasNext,
    }
    // A real live page turn needs its static frame invalidated as soon as the
    // engine has moved the visible page. The coordinator still commits/saves
    // only after the frame; this flag is for native draw scheduling, not save.
    const liveTurn = staticMode() && !passive && nav.active?.kind === 'turn' &&
        nav.active.started && !nav.active.stale
    send('place', visiblePlace, { staticPage: staticMode(), traceId: activeTurnTrace, liveTurn })
    if (d.reason === 'scroll') noteScrollRelocate()
    if (passive) {
        if (ready) scheduleStartupReconcile()
    }
})
window.addEventListener("error", e => console.error(e.message, e.error?.stack))
const afterLayout = () => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)))
async function start({ config, location, bookmarks, session, measure }) {
    prefs = config
    annotations.init(session,bookmarks)
    const blob = await (await fetch('/book.epub')).blob()
    if (measure) send('measure', 1)
    bookSource = new File([blob], 'book.epub', { type: 'application/epub+zip' })
    await view.open(bookSource)
    watchRendererScroll()

    if (measure) send('measure', 2)
    send('toc', toc(view.book.toc))
    buildChapters()
    sendChapters()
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
    retainOpening(location)
    // The opening target, not a transient short-viewport page, is the
    // confirmed position that recovery must preserve.
    committedCfi = startupTarget?.cfi || lastCfi || ''
    committedSection = visiblePlace?.section ?? lastSection ?? null
    ready = true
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
    cancelScrollTracking()
    const opening = resize && !annotations.locked()
        ? reflow?.opening ?? (startupTarget && startupTargetValid(startupTarget)
            ? startupTarget.location : null) : null
    if (opening?.cfi?.startsWith('epubcfi(')) anchor = opening.cfi
    annotations.clear()
    moved = false
    const current = ++generation
    navVersion++
    // A turn that was already running when the layout changed is invalidated
    // here. A turn queued AFTER this reflow must wait for it; the reflow must
    // not wait for that newer turn or the two would deadlock.
    const priorActive = nav.active
    // A turn still waiting for the previous reflow has not touched the engine;
    // waiting for it here would deadlock the very layout it is waiting on.
    const priorStarted = !!priorActive && (priorActive.kind !== 'turn' || priorActive.started)
    if (nav.active?.kind === 'turn' && nav.active.started) {
        nav.active.stale = true
        cancelTurnAnimation()
    }
    clearTimeout(reflow?.timer)
    reflow?.resolve?.()
    const pending = reflow = { anchor, opening }
    if (opening) pending.finished = new Promise(resolve => { pending.resolve = resolve })
    pending.timer = setTimeout(async () => {
        if (current !== generation) return
        try {
            // A config command can arrive while one engine operation is still
            // settling. Let it unwind first so render and goTo never overlap.
            const idleBegin = performance.now()
            while (current === generation && priorStarted && nav.active === priorActive &&
                performance.now() - idleBegin < NAV_TURN_TIMEOUT)
                await sleep(12)
            if (current !== generation) return
            if (priorStarted && nav.active === priorActive) return
            if (!opening) anchor = stableCfi || committedCfi || lastCfi || anchor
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
            prefs.eink !== arg.eink || prefs.turnAnim !== arg.turnAnim ||
            prefs.reduceMotion !== arg.reduceMotion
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
            if (typeof arg === "boolean") return await turn(arg)
            return await turn(arg.forward, arg.id)
        } finally { pageKeys-- }
    }
    if (type === 'jump') {
        return requestNavigation('jump', arg)
    }
    if (type === 'fraction') {
        const fraction = arg && typeof arg === 'object' ? arg.fraction : arg
        const id = arg && typeof arg === 'object' ? arg.id : null
        return requestNavigation('fraction', fraction, id)
    }
    if (type === 'chapter') {
        return requestNavigation('chapter', !!arg)
    }
    if (type === 'marks') return annotations.update(arg)
    if (type === 'clearSelection') {
        cancelScrollTracking()
        barrierVersion++
        if (nav.active?.kind === 'turn') {
            nav.active.stale = true
            cancelTurnAnimation()
        }
        return annotations.clear()
    }
    if (type === 'panel') {
        cancelScrollTracking()
        barrierVersion++
        if (arg) {
            dropQueuedTurns()
            if (nav.active?.kind === 'turn') {
                nav.active.stale = true
                cancelTurnAnimation()
            }
        }
        return annotations.block(arg)
    }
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
reducedMotionQuery?.addEventListener?.('change', () => { if (ready) applyAnimationAttributes() })
document.addEventListener('visibilitychange', () => { if (ready) applyAnimationAttributes() })
window.reader = (type, arg) => command(type, arg).catch(error => { console.error(String(error), error.stack); send('error', type) })
send('boot', true)
