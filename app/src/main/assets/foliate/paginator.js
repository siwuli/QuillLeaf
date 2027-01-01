const debounce = (f, wait, immediate) => {
    let timeout
    return (...args) => {
        const later = () => {
            timeout = null
            if (!immediate) f(...args)
        }
        const callNow = immediate && !timeout
        if (timeout) clearTimeout(timeout)
        timeout = setTimeout(later, wait)
        if (callNow) f(...args)
    }
}

// collapsed range doesn't return client rects sometimes (or always?)
// try make get a non-collapsed range or element
const uncollapse = range => {
    if (!range?.collapsed) return range
    const { endOffset, endContainer } = range
    if (endContainer.nodeType === 1) {
        const node = endContainer.childNodes[endOffset]
        if (node?.nodeType === 1) return node
        return endContainer
    }
    if (endOffset + 1 < endContainer.length) range.setEnd(endContainer, endOffset + 1)
    else if (endOffset > 1) range.setStart(endContainer, endOffset - 1)
    else return endContainer.parentNode
    return range
}

const makeRange = (doc, node, start, end = start) => {
    const range = doc.createRange()
    range.setStart(node, start)
    range.setEnd(node, end)
    return range
}

// use binary search to find an offset value in a text node
const bisectNode = (doc, node, cb, start = 0, end = node.nodeValue.length) => {
    if (end - start === 1) {
        const result = cb(makeRange(doc, node, start), makeRange(doc, node, end))
        return result < 0 ? start : end
    }
    const mid = Math.floor(start + (end - start) / 2)
    const result = cb(makeRange(doc, node, start, mid), makeRange(doc, node, mid, end))
    return result < 0 ? bisectNode(doc, node, cb, start, mid)
        : result > 0 ? bisectNode(doc, node, cb, mid, end) : mid
}

const { SHOW_ELEMENT, SHOW_TEXT, SHOW_CDATA_SECTION,
    FILTER_ACCEPT, FILTER_REJECT, FILTER_SKIP } = NodeFilter

const filter = SHOW_ELEMENT | SHOW_TEXT | SHOW_CDATA_SECTION

// needed cause there seems to be a bug in `getBoundingClientRect()` in Firefox
// where it fails to include rects that have zero width and non-zero height
// (CSSOM spec says "rectangles [...] of which the height or width is not zero")
// which makes the visible range include an extra space at column boundaries
const getBoundingClientRect = target => {
    let top = Infinity, right = -Infinity, left = Infinity, bottom = -Infinity
    for (const rect of target.getClientRects()) {
        left = Math.min(left, rect.left)
        top = Math.min(top, rect.top)
        right = Math.max(right, rect.right)
        bottom = Math.max(bottom, rect.bottom)
    }
    return new DOMRect(left, top, right - left, bottom - top)
}

const makeVisibleRangeScanner = (doc, start, end, mapRect) => {
    // first get all visible nodes
    const acceptNode = node => {
        const name = node.localName?.toLowerCase()
        // ignore all scripts, styles, and their children
        if (name === 'script' || name === 'style') return FILTER_REJECT
        if (node.nodeType === 1) {
            const { left, right } = mapRect(node.getBoundingClientRect())
            // no need to check child nodes if it's completely out of view
            if (right < start || left > end) return FILTER_REJECT
            // elements must be completely in view to be considered visible
            // because you can't specify offsets for elements
            if (left >= start && right <= end) return FILTER_ACCEPT
            // TODO: it should probably allow elements that do not contain text
            // because they can exceed the whole viewport in both directions
            // especially in scrolled mode
        } else {
            // ignore empty text nodes
            if (!node.nodeValue?.trim()) return FILTER_SKIP
            // create range to get rect
            const range = doc.createRange()
            range.selectNodeContents(node)
            const { left, right } = mapRect(range.getBoundingClientRect())
            // it's visible if any part of it is in view
            if (right >= start && left <= end) return FILTER_ACCEPT
        }
        return FILTER_SKIP
    }
    const walker = doc.createTreeWalker(doc.body, filter, { acceptNode })
    let from, to, walked = false, range = null
    const finish = () => {
        if (range) return range
        const first = from ?? doc.body
        const last = to ?? first
        // find the offset at which visibility changes
        const startOffset = first.nodeType === 1 ? 0
            : bisectNode(doc, first, (a, b) => {
                const p = mapRect(getBoundingClientRect(a))
                const q = mapRect(getBoundingClientRect(b))
                if (p.right < start && q.left > start) return 0
                return q.left > start ? -1 : 1
            })
        const endOffset = last.nodeType === 1 ? 0
            : bisectNode(doc, last, (a, b) => {
                const p = mapRect(getBoundingClientRect(a))
                const q = mapRect(getBoundingClientRect(b))
                if (p.right < end && q.left > end) return 0
                return q.left > end ? -1 : 1
            })
        range = doc.createRange()
        range.setStart(first, startOffset)
        range.setEnd(last, endOffset)
        return range
    }
    return {
        step(deadline = performance.now() + 3, maxNodes = 48) {
            if (range) return range
            if (!walked) {
                let count = 0
                while (count < maxNodes) {
                    if ((count & 7) === 0 && performance.now() >= deadline) return null
                    const node = walker.nextNode()
                    if (!node) { walked = true; break }
                    // only the first and last visible nodes matter
                    if (!from) from = node
                    to = node
                    count++
                }
                if (!walked) return null
            }
            if (performance.now() >= deadline) return null
            return finish()
        },
    }
}

const getVisibleRange = (doc, start, end, mapRect) =>
    makeVisibleRangeScanner(doc, start, end, mapRect).step(Infinity, Infinity)

const PAGE_CACHE_LIMIT = 3
const PREPARE_SLICE_MS = 3
const PREPARE_SLICE_NODES = 48

const selectionIsBackward = sel => {
    const range = document.createRange()
    range.setStart(sel.anchorNode, sel.anchorOffset)
    range.setEnd(sel.focusNode, sel.focusOffset)
    return range.collapsed
}

const setSelectionTo = (target, collapse) => {
    let range
    if (target.startContainer) range = target.cloneRange()
    else if (target.nodeType) {
        range = document.createRange()
        range.selectNode(target)
    }
    if (range) {
        const sel = range.startContainer.ownerDocument.defaultView.getSelection()
        if (sel) {
            sel.removeAllRanges()
            if (collapse === -1) range.collapse(true)
            else if (collapse === 1) range.collapse()
            sel.addRange(range)
        }
    }
}

const getDirection = doc => {
    const { defaultView } = doc
    const { writingMode, direction } = defaultView.getComputedStyle(doc.body)
    const vertical = writingMode === 'vertical-rl'
        || writingMode === 'vertical-lr'
    const rtl = doc.body.dir === 'rtl'
        || direction === 'rtl'
        || doc.documentElement.dir === 'rtl'
    return { vertical, rtl }
}

const getBackground = doc => {
    const bodyStyle = doc.defaultView.getComputedStyle(doc.body)
    return bodyStyle.backgroundColor === 'rgba(0, 0, 0, 0)'
        && bodyStyle.backgroundImage === 'none'
        ? doc.defaultView.getComputedStyle(doc.documentElement).background
        : bodyStyle.background
}

const makeMarginals = (length, part) => Array.from({ length }, () => {
    const div = document.createElement('div')
    const child = document.createElement('div')
    div.append(child)
    child.setAttribute('part', part)
    return div
})

const setStylesImportant = (el, styles) => {
    const { style } = el
    for (const [k, v] of Object.entries(styles)) style.setProperty(k, v, 'important')
}

class View {
    #observer = new ResizeObserver(() => this.expand())
    #element = document.createElement('div')
    #iframe = document.createElement('iframe')
    #contentRange = document.createRange()
    #overlayer
    #vertical = false
    #rtl = false
    #column = true
    #size
    #layout = {}
    constructor({ container, onExpand }) {
        this.container = container
        this.onExpand = onExpand
        this.#iframe.setAttribute('part', 'filter')
        this.#element.append(this.#iframe)
        Object.assign(this.#element.style, {
            boxSizing: 'content-box',
            position: 'relative',
            overflow: 'hidden',
            flex: '0 0 auto',
            width: '100%', height: '100%',
            display: 'flex',
            justifyContent: 'center',
            alignItems: 'center',
        })
        Object.assign(this.#iframe.style, {
            overflow: 'hidden',
            border: '0',
            display: 'none',
            width: '100%', height: '100%',
        })
        // `allow-scripts` is needed for events because of WebKit bug
        // https://bugs.webkit.org/show_bug.cgi?id=218086
        this.#iframe.setAttribute('sandbox', 'allow-same-origin')
        this.#iframe.setAttribute('scrolling', 'no')
    }
    get element() {
        return this.#element
    }
    get document() {
        return this.#iframe.contentDocument
    }
    refreshDirection() {
        const doc = this.document
        if (!doc?.documentElement) return { vertical: this.#vertical, rtl: this.#rtl }
        const display = this.#iframe.style.display
        this.#iframe.style.display = 'block'
        const { vertical, rtl } = getDirection(doc)
        this.#iframe.style.display = display
        this.#vertical = vertical
        this.#rtl = rtl
        return { vertical, rtl }
    }
    async load(src, afterLoad, beforeRender) {
        if (typeof src !== 'string') throw new Error(`${src} is not string`)
        return new Promise(resolve => {
            this.#iframe.addEventListener('load', () => {
                const doc = this.document
                afterLoad?.(doc)

                // it needs to be visible for Firefox to get computed style
                this.#iframe.style.display = 'block'
                const { vertical, rtl } = getDirection(doc)
                const background = getBackground(doc)
                this.#iframe.style.display = 'none'

                this.#vertical = vertical
                this.#rtl = rtl

                this.#contentRange.selectNodeContents(doc.body)
                const layout = beforeRender?.({ vertical, rtl, background })
                this.#iframe.style.display = 'block'
                this.render(layout)
                this.#observer.observe(doc.body)

                // the resize observer above doesn't work in Firefox
                // (see https://bugzilla.mozilla.org/show_bug.cgi?id=1832939)
                // until the bug is fixed we can at least account for font load
                doc.fonts.ready.then(() => this.expand())

                resolve()
            }, { once: true })
            this.#iframe.src = src
        })
    }
    render(layout) {
        if (!layout) return
        this.#column = layout.flow !== 'scrolled'
        this.#layout = layout
        if (this.#column) this.columnize(layout)
        else this.scrolled(layout)
    }
    scrolled({ gap, columnWidth }) {
        const vertical = this.#vertical
        const doc = this.document
        setStylesImportant(doc.documentElement, {
            'box-sizing': 'border-box',
            'padding': vertical ? `${gap}px 0` : `0 ${gap}px`,
            'column-width': 'auto',
            'height': 'auto',
            'width': 'auto',
        })
        setStylesImportant(doc.body, {
            [vertical ? 'max-height' : 'max-width']: `${columnWidth}px`,
            'margin': 'auto',
        })
        this.setImageSize()
        this.expand()
    }
    columnize({ width, height, gap, columnWidth }) {
        const vertical = this.#vertical
        this.#size = vertical ? height : width

        const doc = this.document
        setStylesImportant(doc.documentElement, {
            'box-sizing': 'border-box',
            'column-width': `${Math.trunc(columnWidth)}px`,
            'column-gap': `${gap}px`,
            'column-fill': 'auto',
            ...(vertical
                ? { 'width': `${width}px` }
                : { 'height': `${height}px` }),
            'padding': vertical ? `${gap / 2}px 0` : `0 ${gap / 2}px`,
            'overflow': 'hidden',
            // force wrap long words
            'overflow-wrap': 'break-word',
            // reset some potentially problematic props
            'position': 'static', 'border': '0', 'margin': '0',
            'max-height': 'none', 'max-width': 'none',
            'min-height': 'none', 'min-width': 'none',
            // fix glyph clipping in WebKit
            '-webkit-line-box-contain': 'block glyphs replaced',
        })
        setStylesImportant(doc.body, {
            'max-height': 'none',
            'max-width': 'none',
            'margin': '0',
        })
        this.setImageSize()
        this.expand()
    }
    setImageSize() {
        const { width, height, margin } = this.#layout
        const vertical = this.#vertical
        const doc = this.document
        for (const el of doc.body.querySelectorAll('img, svg, video')) {
            // preserve max size if they are already set
            const { maxHeight, maxWidth } = doc.defaultView.getComputedStyle(el)
            setStylesImportant(el, {
                'max-height': vertical
                    ? (maxHeight !== 'none' && maxHeight !== '0px' ? maxHeight : '100%')
                    : `${height - margin * 2}px`,
                'max-width': vertical
                    ? `${width - margin * 2}px`
                    : (maxWidth !== 'none' && maxWidth !== '0px' ? maxWidth : '100%'),
                'object-fit': 'contain',
                'page-break-inside': 'avoid',
                'break-inside': 'avoid',
                'box-sizing': 'border-box',
            })
        }
    }
    expand() {
        const { documentElement } = this.document
        if (this.#column) {
            const side = this.#vertical ? 'height' : 'width'
            const otherSide = this.#vertical ? 'width' : 'height'
            const contentRect = this.#contentRange.getBoundingClientRect()
            const rootRect = documentElement.getBoundingClientRect()
            // offset caused by column break at the start of the page
            // which seem to be supported only by WebKit and only for horizontal writing
            const contentStart = this.#vertical ? 0
                : this.#rtl ? rootRect.right - contentRect.right : contentRect.left - rootRect.left
            const contentSize = contentStart + contentRect[side]
            const pageCount = Math.ceil(contentSize / this.#size)
            const expandedSize = pageCount * this.#size
            this.#element.style.padding = '0'
            this.#iframe.style[side] = `${expandedSize}px`
            this.#element.style[side] = `${expandedSize + this.#size * 2}px`
            this.#iframe.style[otherSide] = '100%'
            this.#element.style[otherSide] = '100%'
            documentElement.style[side] = `${this.#size}px`
            if (this.#overlayer) {
                this.#overlayer.element.style.margin = '0'
                this.#overlayer.element.style.left = this.#vertical ? '0' : `${this.#size}px`
                this.#overlayer.element.style.top = this.#vertical ? `${this.#size}px` : '0'
                this.#overlayer.element.style[side] = `${expandedSize}px`
                this.#overlayer.redraw()
            }
        } else {
            const side = this.#vertical ? 'width' : 'height'
            const otherSide = this.#vertical ? 'height' : 'width'
            const contentSize = documentElement.getBoundingClientRect()[side]
            const expandedSize = contentSize
            const { margin } = this.#layout
            const padding = this.#vertical ? `0 ${margin}px` : `${margin}px 0`
            this.#element.style.padding = padding
            this.#iframe.style[side] = `${expandedSize}px`
            this.#element.style[side] = `${expandedSize}px`
            this.#iframe.style[otherSide] = '100%'
            this.#element.style[otherSide] = '100%'
            if (this.#overlayer) {
                this.#overlayer.element.style.margin = padding
                this.#overlayer.element.style.left = '0'
                this.#overlayer.element.style.top = '0'
                this.#overlayer.element.style[side] = `${expandedSize}px`
                this.#overlayer.redraw()
            }
        }
        this.onExpand()
    }
    set overlayer(overlayer) {
        this.#overlayer = overlayer
        this.#element.append(overlayer.element)
    }
    get overlayer() {
        return this.#overlayer
    }
    destroy() {
        if (this.document) this.#observer.unobserve(this.document.body)
    }
}

// NOTE: everything here assumes the so-called "negative scroll type" for RTL
export class Paginator extends HTMLElement {
    static observedAttributes = [
        'flow', 'gap', 'margin',
        'max-inline-size', 'max-block-size', 'max-column-count',
    ]
    #root = this.attachShadow({ mode: 'closed' })
    #observer = new ResizeObserver(() => this.render())
    #top
    #background
    #container
    #header
    #footer
    #view
    #vertical = false
    #rtl = false
    #margin = 0
    #index = -1
    #anchor = 0 // anchor view to a fraction (0-1), Range, or Element
    #justAnchored = false
    #locked = false // while true, prevent any further navigation
    #animation = null
    #layoutEpoch = 0 // invalidates a turn whose animation/layout was superseded
    #ghost = null
    #ghostLayer = null
    #ghostShown = false
    #ghostFrozen = false
    #sectionSrc = null
    #layoutInfo = null
    #styles
    #styleMap = new WeakMap()
    #mediaQuery = matchMedia('(prefers-color-scheme: dark)')
    #mediaQueryListener
    #scrollBounds
    #touchState
    #touchScrolled
    #lastVisibleRange
    #cache = new Map()
    #cacheGeneration = 0
    #docIds = new WeakMap()
    #docId = 0
    #mutationObserver
    #prepareCFI
    #prepareIdle
    #prepareJobs = []
    #prepareToken = 0
    #lastSnapshot
    #lastTurnDir = 1
    #viewportChanged = () => this.#invalidateLayout()
    lastCacheHit = null
    lastPrepareMs = 0
    lastCacheGeneration = -1
    lastCfiMs = 0
    lastCommitMs = 0
    constructor() {
        super()
        this.#root.innerHTML = `<style>
        :host {
            display: block;
            container-type: size;
        }
        :host, #top {
            box-sizing: border-box;
            position: relative;
            overflow: hidden;
            width: 100%;
            height: 100%;
        }
        #top {
            --_gap: 7%;
            --_margin: 48px;
            --_max-inline-size: 720px;
            --_max-block-size: 1440px;
            --_max-column-count: 2;
            --_max-column-count-portrait: 1;
            --_max-column-count-spread: var(--_max-column-count);
            --_half-gap: calc(var(--reader-side, var(--_gap)) / 2);
            --_max-width: calc(var(--_max-inline-size) * var(--_max-column-count-spread));
            --_max-height: var(--_max-block-size);
            display: grid;
            grid-template-columns:
                minmax(var(--_half-gap), 1fr)
                var(--_half-gap)
                minmax(0, calc(var(--_max-width) - var(--_gap)))
                var(--_half-gap)
                minmax(var(--_half-gap), 1fr);
            grid-template-rows:
                var(--_margin)
                minmax(0, 1fr)
                var(--_margin);
        }
        #top.vertical {
            --_max-column-count-spread: var(--_max-column-count-portrait);
            --_max-width: var(--_max-block-size);
            --_max-height: calc(var(--_max-inline-size) * var(--_max-column-count-spread));
        }
        @container (orientation:portrait) {
            #top { --_max-column-count-spread: var(--_max-column-count-portrait); }
            #top.vertical { --_max-column-count-spread: var(--_max-column-count); }
        }        #background {
            grid-column: 1 / -1;
            grid-row: 1 / -1;
        }
        #container {
            grid-column: 2 / 5;
            grid-row: 2;
            overflow: hidden;
        }
        :host([turn-mode="cover"]) #container {
            position: relative;
            z-index: 2;
        }
        #ghost-layer {
            position: absolute;
            display: none;
            overflow: hidden;
            pointer-events: none;
            z-index: 1;
        }
        /* Static pages keep the iframe and its overlayer in one clipped viewport.
           There is no smooth scroll, transition or intermediate frame. */
        :host([static-pages]:not([flow="scrolled"])) #container {
            min-width: 0;
            min-height: 0;
            overflow: clip;
        }
        :host([flow="scrolled"]) #container {
            grid-column: 1 / -1;
            grid-row: 1 / -1;
            overflow: auto;
        }
        /* Featherbook: vertical columns run along the physical Y axis. Keep
           horizontal gutters physical even in authored vertical chapters. */
        #top.vertical #container {
            grid-column: 1 / -1;
            margin-left: var(--reader-side, 0px);
            margin-right: var(--reader-side, 0px);
        }
        #header {
            grid-column: 3 / 4;
            grid-row: 1;
        }
        #footer {
            grid-column: 3 / 4;
            grid-row: 3;
            align-self: end;
        }
        #header, #footer {
            display: grid;
            height: var(--_margin);
        }
        :is(#header, #footer) > * {
            display: flex;
            align-items: center;
            min-width: 0;
        }
        :is(#header, #footer) > * > * {
            width: 100%;
            overflow: hidden;
            white-space: nowrap;
            text-overflow: ellipsis;
            text-align: center;
            font-size: .75em;
            opacity: .6;
        }
        </style>
        <div id="top">
            <div id="background" part="filter"></div>
            <div id="header"></div>
            <div id="container"></div>
            <div id="ghost-layer"></div>
            <div id="footer"></div>
        </div>
        `

        this.#top = this.#root.getElementById('top')
        this.#background = this.#root.getElementById('background')
        this.#container = this.#root.getElementById('container')
        this.#header = this.#root.getElementById('header')
        this.#footer = this.#root.getElementById('footer')
        this.#ghostLayer = this.#root.getElementById('ghost-layer')

        this.#observer.observe(this.#container)
        this.#container.addEventListener('scroll', () => this.dispatchEvent(new Event('scroll')))
        this.#container.addEventListener('scroll', debounce(() => {
            if (this.scrolled) {
                if (this.#justAnchored) this.#justAnchored = false
                else this.#afterScroll('scroll')
            }
        }, 250))

        const opts = { passive: false }
        this.addEventListener('touchstart', this.#onTouchStart.bind(this), opts)
        this.addEventListener('touchmove', this.#onTouchMove.bind(this), opts)
        this.addEventListener('touchend', this.#onTouchEnd.bind(this))
        this.addEventListener('load', ({ detail: { doc } }) => {
            doc.addEventListener('touchstart', this.#onTouchStart.bind(this), opts)
            doc.addEventListener('touchmove', this.#onTouchMove.bind(this), opts)
            doc.addEventListener('touchend', this.#onTouchEnd.bind(this))
        })

        this.addEventListener('relocate', ({ detail }) => {
            if (detail.reason === 'selection') setSelectionTo(this.#anchor, 0)
            else if (detail.reason === 'navigation') {
                if (this.#anchor === 1) setSelectionTo(detail.range, 1)
                else if (typeof this.#anchor === 'number')
                    setSelectionTo(detail.range, -1)
                else setSelectionTo(this.#anchor, -1)
            }
        })
        const checkPointerSelection = debounce((range, sel) => {
            if (!sel.rangeCount || sel.isCollapsed || sel.anchorNode?.ownerDocument !== this.#view?.document) return
            const selRange = sel.getRangeAt(0)
            const backward = selectionIsBackward(sel)
            if (backward && selRange.compareBoundaryPoints(Range.START_TO_START, range) < 0 && this.page > 1)
                this.prev()
            else if (!backward && selRange.compareBoundaryPoints(Range.END_TO_END, range) > 0 && this.page < this.pages - 2)
                this.next()
        }, 700)
        this.addEventListener('load', ({ detail: { doc } }) => {
            let isPointerSelecting = false
            doc.addEventListener('pointerdown', () => isPointerSelecting = true)
            doc.addEventListener('pointerup', () => isPointerSelecting = false)
            let isKeyboardSelecting = false
            doc.addEventListener('keydown', () => isKeyboardSelecting = true)
            doc.addEventListener('keyup', () => isKeyboardSelecting = false)
            doc.addEventListener('selectionchange', () => {
                if (this.scrolled) return
                const range = this.#lastVisibleRange
                if (!range) return
                const sel = doc.getSelection()
                if (!sel.rangeCount) return
                if (isPointerSelecting && sel.type === 'Range')
                    checkPointerSelection(range, sel)
                else if (isKeyboardSelecting) {
                    const selRange = sel.getRangeAt(0).cloneRange()
                    const backward = selectionIsBackward(sel)
                    if (!backward) selRange.collapse()
                    this.#scrollToAnchor(selRange)
                }
            })
            // Clicking a link can navigate before its deferred focus reveal.
            // Do not let that reveal send us back from the destination.
            let focusVersion = 0
            doc.addEventListener('click', e => {
                if (e.target.closest?.('a[href]')) focusVersion++
            }, true)
            doc.addEventListener('focusin', e => {
                if (this.scrolled) return
                const version = ++focusVersion
                // WebKit requires a frame boundary for focus.
                requestAnimationFrame(() => {
                    if (version === focusVersion && doc === this.#view?.document && doc.activeElement === e.target)
                        this.#scrollToAnchor(e.target)
                })
            })
        })

        this.#mediaQueryListener = () => {
            if (!this.#view) return
            this.#background.style.background = getBackground(this.#view.document)
        }
        this.#mediaQuery.addEventListener('change', this.#mediaQueryListener)
        globalThis.visualViewport?.addEventListener('resize', this.#viewportChanged)
    }
    attributeChangedCallback(name, _, value) {
        switch (name) {
            case 'flow':
                this.render()
                break
            case 'gap':
            case 'margin':
            case 'max-block-size':
            case 'max-column-count':
                this.#top.style.setProperty('--_' + name, value)
                break
            case 'max-inline-size':
                // needs explicit `render()` as it doesn't necessarily resize
                this.#top.style.setProperty('--_' + name, value)
                this.render()
                break
        }
    }
    open(book) {
        this.bookDir = book.dir
        this.sections = book.sections
        book.transformTarget?.addEventListener('data', ({ detail }) => {
            if (detail.type !== 'text/css') return
            const w = innerWidth
            const h = innerHeight
            detail.data = Promise.resolve(detail.data).then(data => data
                // unprefix as most of the props are (only) supported unprefixed
                .replace(/(?<=[{\s;])-epub-/gi, '')
                // replace vw and vh as they cause problems with layout
                .replace(/(\d*\.?\d+)vw/gi, (_, d) => parseFloat(d) * w / 100 + 'px')
                .replace(/(\d*\.?\d+)vh/gi, (_, d) => parseFloat(d) * h / 100 + 'px')
                // `page-break-*` unsupported in columns; replace with `column-break-*`
                .replace(/page-break-(after|before|inside)\s*:/gi, (_, x) =>
                    `-webkit-column-break-${x}:`)
                .replace(/break-(after|before|inside)\s*:\s*(avoid-)?page/gi, (_, x, y) =>
                    `break-${x}: ${y ?? ''}column`))
        })
    }
    #createView() {
        this.#invalidateLayout()
        this.#columnOffset = null
        this.#destroyGhost()
        if (this.#view) {
            this.#view.destroy()
            this.#container.removeChild(this.#view.element)
        }
        this.#view = new View({
            container: this,
            onExpand: () => {
                this.#invalidateLayout()
                // The previous view's anchor must not relocate a new static
                // chapter before #display applies its actual destination.
                if (!this.#loadingStaticSection) this.#scrollToAnchor(this.#anchor)
            },
        })
        this.#container.append(this.#view.element)
        return this.#view
    }
    #beforeRender({ vertical, rtl, background }) {
        this.#vertical = vertical
        this.#rtl = rtl
        this.#top.classList.toggle('vertical', vertical)

        // set background to `doc` background
        // this is needed because the iframe does not fill the whole element
        this.#background.style.background = background

        const { width, height } = this.#container.getBoundingClientRect()
        const size = vertical ? height : width

        const style = getComputedStyle(this.#top)
        const maxInlineSize = parseFloat(style.getPropertyValue('--_max-inline-size'))
        const maxColumnCount = parseInt(style.getPropertyValue('--_max-column-count-spread'))
        const margin = parseFloat(style.getPropertyValue('--_margin'))
        this.#margin = margin

        const g = vertical && style.getPropertyValue('--reader-side') ? 0 : parseFloat(style.getPropertyValue('--_gap')) / 100
        // The gap will be a percentage of the #container, not the whole view.
        // This means the outer padding will be bigger than the column gap. Let
        // `a` be the gap percentage. The actual percentage for the column gap
        // will be (1 - a) * a. Let us call this `b`.
        //
        // To make them the same, we start by shrinking the outer padding
        // setting to `b`, but keep the column gap setting the same at `a`. Then
        // the actual size for the column gap will be (1 - b) * a. Repeating the
        // process again and again, we get the sequence
        //     x₁ = (1 - b) * a
        //     x₂ = (1 - x₁) * a
        //     ...
        // which converges to x = (1 - x) * a. Solving for x, x = a / (1 + a).
        // So to make the spacing even, we must shrink the outer padding with
        //     f(x) = x / (1 + x).
        // But we want to keep the outer padding, and make the inner gap bigger.
        // So we apply the inverse, f⁻¹ = -x / (x - 1) to the column gap.
        // Avoid percentage rounding drift across hundreds of pages.
        const side = parseFloat(style.getPropertyValue('--reader-side'))
        const gap = Number.isFinite(side) ? (vertical ? 0 : side) : -g / (g - 1) * size

        const flow = this.getAttribute('flow')
        if (flow === 'scrolled') {
            // FIXME: vertical-rl only, not -lr
            this.setAttribute('dir', vertical ? 'rtl' : 'ltr')
            this.#top.style.padding = '0'
            const columnWidth = maxInlineSize

            this.heads = null
            this.feet = null
            this.#header.replaceChildren()
            this.#footer.replaceChildren()

            const result = { flow, margin, gap, columnWidth }
            this.#layoutInfo = result
            return result
        }

        const divisor = Math.min(maxColumnCount, Math.ceil(size / maxInlineSize))
        const columnWidth = (size / divisor) - gap
        this.setAttribute('dir', rtl ? 'rtl' : 'ltr')

        const marginalDivisor = vertical
            ? Math.min(2, Math.ceil(width / maxInlineSize))
            : divisor
        const marginalStyle = {
            gridTemplateColumns: `repeat(${marginalDivisor}, 1fr)`,
            gap: `${gap}px`,
            direction: this.bookDir === 'rtl' ? 'rtl' : 'ltr',
        }
        Object.assign(this.#header.style, marginalStyle)
        Object.assign(this.#footer.style, marginalStyle)
        const heads = makeMarginals(marginalDivisor, 'head')
        const feet = makeMarginals(marginalDivisor, 'foot')
        this.heads = heads.map(el => el.children[0])
        this.feet = feet.map(el => el.children[0])
        this.#header.replaceChildren(...heads)
        this.#footer.replaceChildren(...feet)

        const result = { height, width, margin, gap, columnWidth }
        this.#layoutInfo = result
        return result
    }
    render() {
        this.#layoutEpoch++
        this.#cancelScrollAnimation()
        this.#destroyGhost()
        if (!this.#view) return
        const direction = this.#view.refreshDirection?.()
        if (direction) {
            this.#vertical = direction.vertical
            this.#rtl = direction.rtl
        }
        this.#view.render(this.#beforeRender({
            vertical: this.#vertical,
            rtl: this.#rtl,
        }))
        this.#scrollToAnchor(this.#anchor)
    }
    get scrolled() {
        return this.getAttribute('flow') === 'scrolled'
    }
    get scrollProp() {
        const { scrolled } = this
        return this.#vertical ? (scrolled ? 'scrollLeft' : 'scrollTop')
            : scrolled ? 'scrollTop' : 'scrollLeft'
    }
    get sideProp() {
        const { scrolled } = this
        return this.#vertical ? (scrolled ? 'width' : 'height')
            : scrolled ? 'height' : 'width'
    }
    get size() {
        return this.#container.getBoundingClientRect()[this.sideProp]
    }
    get viewSize() {
        return this.#view.element.getBoundingClientRect()[this.sideProp]
    }
    #columnOffset = null
    get staticPages() {
        return !this.scrolled && this.hasAttribute('static-pages')
    }
    get start() {
        return Math.abs(this.staticPages ? this.#columnOffset ?? 0 : this.#container[this.scrollProp])
    }
    get end() {
        return this.start + this.size
    }
    get page() {
        return Math.floor(((this.start + this.end) / 2) / this.size)
    }
    get pages() {
        return Math.round(this.viewSize / this.size)
    }
    // Chromium can scroll to the first link before the Android key reaches
    // the bridge, bypassing Foliate navigation entirely. Undo just that raw
    // scroll, relative to the last committed bounds. No relocate or synthetic turn.
    restorePageAfterLinkFocus() {
        if (this.staticPages || this.scrolled || this.#locked || this.#animation || this.#touchScrolled ||
            !this.#scrollBounds || globalThis.visualViewport?.scale > 1) return
        const [offset] = this.#scrollBounds
        if (this.#container[this.scrollProp] !== offset) this.#container[this.scrollProp] = offset
    }
    // A trusted user scroll must not be swallowed by the suppression flag left
    // by the last programmatic anchor. Reader owns the trusted-input gate.
    beginUserScroll() {
        if (this.scrolled) this.#justAnchored = false
    }
    scrollBy(dx, dy) {
        const delta = this.#vertical ? dy : dx
        const element = this.#container
        const { scrollProp } = this
        const [offset, a, b] = this.#scrollBounds
        const rtl = this.#rtl
        const min = rtl ? offset - b : offset - a
        const max = rtl ? offset + a : offset + b
        element[scrollProp] = Math.max(min, Math.min(max,
            element[scrollProp] + delta))
    }
    snap(vx, vy) {
        const velocity = this.#vertical ? vy : vx
        const [offset, a, b] = this.#scrollBounds
        const { start, end, pages, size } = this
        const min = Math.abs(offset) - a
        const max = Math.abs(offset) + b
        const d = velocity * (this.#rtl ? -size : size)
        const page = Math.floor(
            Math.max(min, Math.min(max, (start + end) / 2
                + (isNaN(d) ? 0 : d))) / size)

        this.#scrollToPage(page, 'snap').then(committed => {
            if (!committed) return
            const dir = page <= 0 ? -1 : page >= pages - 1 ? 1 : null
            if (dir) return this.#goTo({
                index: this.#adjacentIndex(dir),
                anchor: dir < 0 ? () => 1 : () => 0,
            })
        })
    }
    #onTouchStart(e) {
        const touch = e.changedTouches[0]
        this.#touchState = {
            x: touch?.screenX, y: touch?.screenY,
            t: e.timeStamp,
            vx: 0, xy: 0,
        }
    }
    #onTouchMove(e) {
        const state = this.#touchState
        if (state.pinched) return
        state.pinched = globalThis.visualViewport.scale > 1
        if (this.scrolled || state.pinched) return
        if (e.touches.length > 1) {
            if (this.#touchScrolled) e.preventDefault()
            return
        }
        e.preventDefault()
        const touch = e.changedTouches[0]
        const x = touch.screenX, y = touch.screenY
        const dx = state.x - x, dy = state.y - y
        const dt = e.timeStamp - state.t
        state.x = x
        state.y = y
        state.t = e.timeStamp
        state.vx = dx / dt
        state.vy = dy / dt
        this.#touchScrolled = true
        this.scrollBy(dx, dy)
    }
    #onTouchEnd() {
        this.#touchScrolled = false
        if (this.scrolled) return

        // XXX: Firefox seems to report scale as 1... sometimes...?
        // at this point I'm basically throwing `requestAnimationFrame` at
        // anything that doesn't work
        requestAnimationFrame(() => {
            if (globalThis.visualViewport.scale === 1)
                this.snap(this.#touchState.vx, this.#touchState.vy)
        })
    }
    // allows one to process rects as if they were LTR and horizontal
    #getRectMapper(snapshot) {
        if (this.scrolled) {
            const size = snapshot?.viewSize ?? this.viewSize
            const margin = this.#margin
            return this.#vertical
                ? ({ left, right }) =>
                    ({ left: size - right - margin, right: size - left - margin })
                : ({ top, bottom }) => ({ left: top + margin, right: bottom + margin })
        }
        const pxSize = snapshot ? snapshot.pages * snapshot.size : this.pages * this.size
        return this.#rtl
            ? ({ left, right }) =>
                ({ left: pxSize - right, right: pxSize - left })
            : this.#vertical
                ? ({ top, bottom }) => ({ left: top, right: bottom })
                : f => f
    }
    async #scrollToRect(rect, reason) {
        if (this.scrolled) {
            const offset = this.#getRectMapper()(rect).left - this.#margin
            return this.#scrollTo(offset, reason)
        }
        const offset = this.#getRectMapper()(rect).left
        return this.#scrollToPage(Math.floor(offset / this.size) + (this.#rtl ? -1 : 1), reason)
    }
    #cancelScrollAnimation() {
        const animation = this.#animation
        if (!animation) return
        animation.cancel()
        this.#animation = null
        this.#layoutEpoch++
        if (this.#view?.element) {
            this.#view.element.style.transform = ''
            this.#view.element.style.clipPath = ''
        }
        this.#ghostShown = false
        this.#ghostFrozen = false
        if (this.#ghostLayer) this.#ghostLayer.style.display = 'none'
    }
    #startScrollAnimation(from, to, duration) {
        const view = this.#view?.element
        if (!view?.animate || document.hidden || !(duration > 0)) return null
        const horizontal = this.scrollProp === 'scrollLeft'
        const delta = from - to
        const transform = horizontal
            ? `translate3d(${delta}px, 0, 0)` : `translate3d(0, ${delta}px, 0)`
        const animation = view.animate(
            [{ transform: 'translate3d(0, 0, 0)' }, { transform }],
            { duration, easing: 'cubic-bezier(0.22, 0.7, 0.24, 1)', fill: 'forwards' },
        )
        this.#animation = animation
        return animation
    }
    #destroyGhost() {
        if (this.#ghost?.view) {
            try { this.#ghost.view.destroy() } catch {}
        }
        this.#ghost = null
        this.#ghostShown = false
        this.#ghostFrozen = false
        if (this.#ghostLayer) {
            this.#ghostLayer.replaceChildren()
            this.#ghostLayer.style.display = 'none'
        }
    }
    #hideGhost() {
        this.#ghostShown = false
        this.#ghostFrozen = false
        if (this.#ghostLayer) this.#ghostLayer.style.display = 'none'
    }
    #placeGhostLayer() {
        if (!this.#ghostLayer) return
        const top = this.#top.getBoundingClientRect()
        const container = this.#container.getBoundingClientRect()
        this.#ghostLayer.style.left = (container.left - top.left) + 'px'
        this.#ghostLayer.style.top = (container.top - top.top) + 'px'
        this.#ghostLayer.style.width = container.width + 'px'
        this.#ghostLayer.style.height = container.height + 'px'
        this.#ghostLayer.style.display = this.#ghostShown ? 'block' : 'none'
        this.#ghostLayer.dir = this.#top.dir || ''
        // Re-showing a display:none layer can expose a stale scroll range for
        // one layout pass. Force layout before setting the old page offset.
        void this.#ghostLayer.offsetWidth
    }
    #positionGhost() {
        if (!this.#ghost || !this.#view || !this.#ghostLayer) return
        if (this.#ghostFrozen) return
        this.#placeGhostLayer()
        if (!this.#ghostShown) return
        // The ghost is a real second render of the outgoing page. Position its
        // scroll viewport exactly like the main container, including RTL.
        this.#ghostLayer[this.scrollProp] = this.#container[this.scrollProp]
    }
    async #prepareCover() {
        if (this.staticPages || this.scrolled || !this.#view || !this.#sectionSrc || !this.#layoutInfo)
            return false
        this.#ghostShown = true
        this.#ghostFrozen = false
        // The layer must already have real dimensions while the ghost iframe
        // loads; display:none would make its first column layout empty.
        this.#placeGhostLayer()
        try {
            let ghost = this.#ghost
            const reusable = ghost && ghost.src === this.#sectionSrc && ghost.index === this.#index &&
                ghost.view?.document?.defaultView
            if (!reusable) {
                this.#destroyGhost()
                // #destroyGhost hides the layer for normal cleanup; this load
                // needs real layout, so restore it before the iframe attaches.
                this.#ghostShown = true
                this.#placeGhostLayer()
                const layer = this.#ghostLayer
                let view
                view = new View({
                    container: this,
                    onExpand: () => {
                        if (this.#ghost?.view === view) this.#positionGhost()
                    },
                })
                layer.replaceChildren(view.element)
                this.#ghost = { view, src: this.#sectionSrc, index: this.#index }
                const src = this.#sectionSrc
                const afterLoad = doc => {
                    if (!doc?.head) return
                    const before = doc.createElement('style')
                    const after = doc.createElement('style')
                    doc.head.prepend(before)
                    doc.head.append(after)
                    this.#styleMap.set(doc, [before, after])
                    this.#applyStylesTo(doc, this.#styles)
                }
                await view.load(src, afterLoad, () => this.#layoutInfo)
                if (this.#ghost?.view !== view || this.#sectionSrc !== src) return false
                const fonts = view.document?.fonts
                if (fonts?.ready) await Promise.race([fonts.ready, new Promise(resolve => setTimeout(resolve, 500))])
                if (this.#ghost?.view !== view || this.#sectionSrc !== src) return false
                // A custom face can finish after the first expand. Re-columnize
                // before exposing the ghost page so the outgoing text matches.
                view.render(this.#layoutInfo)
                await new Promise(resolve => requestAnimationFrame(resolve))
                if (this.#ghost?.view !== view || this.#sectionSrc !== src) return false
                ghost = this.#ghost
            } else {
                // A hidden display:none layer can shrink its iframe to zero
                // columns. Re-columnize with real bounds before copying the
                // outgoing page's scroll position.
                ghost.view.render(this.#layoutInfo)
                await new Promise(resolve => requestAnimationFrame(resolve))
                if (this.#ghost?.view !== ghost.view || this.#sectionSrc !== ghost.src) return false
            }
            this.#positionGhost()
            // After preparation the old page must remain fixed even if the
            // ghost's own ResizeObserver expands while the main page moves.
            this.#ghostFrozen = true
            return !!ghost
        } catch (error) {
            console.warn('SiwuCover', error)
            this.#destroyGhost()
            return false
        }
    }
    async #animateCover(fromScroll, epoch) {
        const element = this.#view?.element
        if (!element || !this.#ghostLayer || !this.#ghostShown) return false
        const top = this.#top.getBoundingClientRect()
        const container = this.#container.getBoundingClientRect()
        const box = element.getBoundingClientRect()
        // A clip isolates ONLY the destination page in the outgoing/current
        // wide strip. The old page underneath remains the real ghost render.
        const horizontal = this.scrollProp === 'scrollLeft'
        const left = Math.max(0, container.left - box.left)
        const up = Math.max(0, container.top - box.top)
        const clip = horizontal
            ? `inset(0px ${Math.max(0, box.width - left - container.width)}px 0px ${left}px)`
            : `inset(${up}px 0px ${Math.max(0, box.height - up - container.height)}px 0px)`
        const to = this.#container[this.scrollProp]
        const delta = to - fromScroll
        if (!(Math.abs(delta) > 0.5)) return false
        // delta = destination - origin. With the strip already at destination,
        // this starts the clipped destination just outside its incoming edge.
        const transform = horizontal
            ? `translate3d(${delta}px, 0, 0)` : `translate3d(0, ${delta}px, 0)`
        element.style.clipPath = clip
        const duration = Math.max(1, Number(this.getAttribute('turn-duration') ?? 180))
        const animation = element.animate(
            [{ transform }, { transform: 'translate3d(0, 0, 0)' }],
            { duration, easing: 'cubic-bezier(0.22, 0.7, 0.24, 1)', fill: 'forwards' },
        )
        this.#animation = animation
        let finished = true
        try { await animation.finished } catch { finished = false }
        if (!finished || this.#animation !== animation || this.#layoutEpoch !== epoch) {
            if (this.#animation === animation) {
                this.#animation = null
                animation.cancel()
                element.style.transform = ''
                element.style.clipPath = ''
            }
            this.#hideGhost()
            return false
        }
        this.#animation = null
        animation.cancel()
        element.style.transform = ''
        element.style.clipPath = ''
        this.#hideGhost()
        return true
    }
    async #scrollTo(offset, reason, smooth) {
        this.#cancelScrollAnimation()
        if (this.staticPages && this.#view) {
            const snapshot = this.#staticMetrics()
            return this.#scrollToStatic(Math.round(Math.abs(offset) / snapshot.size), reason, snapshot)
        }
        const element = this.#container
        const { scrollProp, size } = this
        if (this.#columnOffset !== null) {
            this.#columnOffset = null
            if (this.#view) {
                this.#view.element.style.transform = ''
            }
        }
        if (element[scrollProp] === offset) {
            this.#scrollBounds = [offset, this.atStart ? 0 : size, this.atEnd ? 0 : size]
            this.#afterScroll(reason)
            return true
        }
        // FIXME: vertical-rl only, not -lr
        if (this.scrolled && this.#vertical) offset = -offset
        const turnMode = this.getAttribute('turn-mode') || 'slide'
        if ((reason === 'snap' || smooth) && this.hasAttribute('animated') && turnMode === 'slide') {
            const duration = Number(this.getAttribute('turn-duration') ?? 300)
            const animation = this.#startScrollAnimation(element[scrollProp], offset, duration)
            if (animation) {
                let finished = true
                await animation.finished.catch(() => { finished = false })
                if (!finished || animation !== this.#animation) {
                    if (this.#animation === animation) {
                        this.#animation = null
                        if (this.#view?.element) this.#view.element.style.transform = ''
                    }
                    return false
                }
                this.#animation = null
                // Commit the real scroll position and release the compositor
                // transform in one task so the final visual frame does not jump.
                element[scrollProp] = offset
                animation.cancel()
                if (this.#view?.element) this.#view.element.style.transform = ''
                this.#scrollBounds = [offset, this.atStart ? 0 : size, this.atEnd ? 0 : size]
                this.#afterScroll(reason)
                return true
            }
        }
        element[scrollProp] = offset
        if (this.#view?.element) this.#view.element.style.transform = ''
        this.#scrollBounds = [offset, this.atStart ? 0 : size, this.atEnd ? 0 : size]
        this.#afterScroll(reason)
        return true
    }
    async #scrollToPage(page, reason, smooth) {
        if (this.staticPages) return this.#scrollToStatic(page, reason)
        const offset = this.size * (this.#rtl ? -page : page)
        return this.#scrollTo(offset, reason, smooth)
    }
    async scrollToAnchor(anchor, select) {
        return this.#scrollToAnchor(anchor, select ? 'selection' : 'navigation')
    }
    async #scrollToAnchor(anchor, reason = 'anchor') {
        this.#cancelPrepare()
        this.#anchor = anchor
        const rects = uncollapse(anchor)?.getClientRects?.()
        // if anchor is an element or a range
        if (rects) {
            // when the start of the range is immediately after a hyphen in the
            // previous column, there is an extra zero width rect in that column
            const rect = Array.from(rects)
                .find(r => r.width > 0 && r.height > 0) || rects[0]
            if (!rect) return
            await this.#scrollToRect(rect, reason)
            return
        }
        // if anchor is a fraction
        if (this.scrolled) {
            await this.#scrollTo(anchor * this.viewSize, reason)
            return
        }
        const { pages } = this
        if (!pages) return
        const textPages = pages - 2
        const newPage = Math.round(anchor * (textPages - 1))
        await this.#scrollToPage(newPage + 1, reason)
    }
    #getVisibleRange() {
        if (this.scrolled) return getVisibleRange(this.#view.document,
            this.start + this.#margin, this.end - this.#margin, this.#getRectMapper())
        const size = this.#rtl ? -this.size : this.size
        return getVisibleRange(this.#view.document,
            this.start - size, this.end - size, this.#getRectMapper())
    }
    #afterScroll(reason) {
        const begin = this.measureRange ? performance.now() : 0
        const range = this.#getVisibleRange()
        if (this.measureRange) this.rangeMs = performance.now() - begin
        this.#lastVisibleRange = range
        // don't set new anchor if relocation was to scroll to anchor
        if (reason !== 'selection' && reason !== 'navigation' && reason !== 'anchor')
            this.#anchor = range
        else this.#justAnchored = true

        const index = this.#index
        const detail = { reason, range, index }
        if (this.scrolled) detail.fraction = this.start / this.viewSize
        else if (this.pages > 0) {
            const { page, pages } = this
            this.#header.style.visibility = page > 1 ? 'visible' : 'hidden'
            detail.fraction = (page - 1) / (pages - 2)
            detail.size = 1 / (pages - 2)
        }
        this.dispatchEvent(new CustomEvent('relocate', { detail }))
    }
    #loadingStaticSection = false
    async #display(promise) {
        const { index, src, anchor, onLoad, select } = await promise
        this.#index = index
        const hasFocus = this.#view?.document?.hasFocus()
        if (src) {
            this.#sectionSrc = src
            const view = this.#createView()
            const afterLoad = doc => {
                if (doc.head) {
                    const $styleBefore = doc.createElement('style')
                    doc.head.prepend($styleBefore)
                    const $style = doc.createElement('style')
                    doc.head.append($style)
                    this.#styleMap.set(doc, [$styleBefore, $style])
                }
                onLoad?.({ doc, index })
            }
            const beforeRender = this.#beforeRender.bind(this)
            this.#loadingStaticSection = this.staticPages && this.#locked
            try {
                await view.load(src, afterLoad, beforeRender)
            } finally {
                this.#loadingStaticSection = false
            }
            this.#watchDocument(view.document)
            this.dispatchEvent(new CustomEvent('create-overlayer', {
                detail: {
                    doc: view.document, index,
                    attach: overlayer => view.overlayer = overlayer,
                },
            }))
            this.#view = view
        }
        await this.scrollToAnchor((typeof anchor === 'function'
            ? anchor(this.#view.document) : anchor) ?? 0, select)
        if (hasFocus) this.focusView()
    }
    #canGoToIndex(index) {
        return index >= 0 && index <= this.sections.length - 1
    }
    async #goTo({ index, anchor, select}) {
        if (index === this.#index) await this.#display({ index, anchor, select })
        else {
            const oldIndex = this.#index
            const onLoad = detail => {
                this.sections[oldIndex]?.unload?.()
                this.setStyles(this.#styles)
                this.dispatchEvent(new CustomEvent('load', { detail }))
            }
            await this.#display(Promise.resolve(this.sections[index].load())
                .then(src => ({ index, src, anchor, onLoad, select }))
                .catch(e => {
                    console.warn(e)
                    console.warn(new Error(`Failed to load section ${index}`))
                    return {}
                }))
        }
    }
    async goTo(target) {
        if (this.#locked) return
        const resolved = await target
        if (this.#canGoToIndex(resolved.index)) return this.#goTo(resolved)
    }
    invalidatePages() {
        this.#invalidateLayout()
    }
    set prepareCFI(handler) {
        this.#prepareCFI = handler
    }
    cancelPrepare() {
        this.#cancelPrepare()
    }
    // Explicit seeks, selection and panel barriers own the next location. Stop
    // the turn animation and release its page-turn lock instead of waiting for
    // a transition that is no longer the user's intent.
    cancelTurnAnimation() {
        this.#cancelScrollAnimation()
    }
    transitionState() {
        // Read-only test/diagnostic view of the real transition (no content or
        // private book data). It reports the actual render layer and animation.
        const element = this.#view?.element
        const computed = element ? getComputedStyle(element) : null
        let tx = 0, ty = 0
        if (computed?.transform && computed.transform !== 'none') {
            const values = computed.transform.match(/matrix(?:3d)?\(([^)]+)\)/)?.[1]
                ?.split(',').map(Number)
            if (values?.length === 6) { tx = values[4]; ty = values[5] }
            else if (values?.length === 16) { tx = values[12]; ty = values[13] }
        }
        return {
            mode: this.getAttribute('turn-mode') || '',
            animated: this.hasAttribute('animated'),
            duration: this.getAttribute('turn-duration') || '0',
            ghost: !!this.#ghost,
            ghostDisplay: this.#ghostLayer?.style.display || 'none',
            ghostScroll: this.#ghostLayer?.[this.scrollProp] ?? 0,
            mainScroll: this.#container[this.scrollProp],
            ghostWidth: this.#ghostLayer?.scrollWidth ?? 0,
            ghostHeight: this.#ghostLayer?.scrollHeight ?? 0,
            animation: !!this.#animation,
            clipPath: element?.style.clipPath || 'none',
            transform: computed?.transform || 'none',
            tx, ty,
            locked: this.#locked,
            page: this.page,
        }
    }
    #invalidateLayout() {
        this.#cacheGeneration++
        this.#cache.clear()
        this.#cancelPrepare()
        this.#lastSnapshot = null
    }
    #cancelPrepare() {
        this.#prepareToken++
        if (this.#prepareIdle) {
            this.#prepareIdle()
            this.#prepareIdle = null
        }
        this.#prepareJobs = []
    }
    #scheduleIdle(run) {
        if (typeof globalThis.requestIdleCallback === 'function') {
            const id = globalThis.requestIdleCallback(run, { timeout: 180 })
            this.#prepareIdle = () => globalThis.cancelIdleCallback(id)
        } else {
            const id = globalThis.setTimeout(() => run(null), 0)
            this.#prepareIdle = () => globalThis.clearTimeout(id)
        }
    }
    #watchDocument(doc) {
        this.#mutationObserver?.disconnect()
        this.#mutationObserver = null
        const Observer = doc.defaultView?.MutationObserver ?? globalThis.MutationObserver
        if (!Observer || !doc.documentElement) return
        const observer = new Observer(() => this.#invalidateLayout())
        observer.observe(doc.documentElement, {
            subtree: true, childList: true, characterData: true, attributes: true,
            attributeFilter: ['style', 'class', 'dir', 'hidden', 'src', 'href', 'width', 'height'],
        })
        this.#mutationObserver = observer
        doc.addEventListener('load', e => {
            const name = e.target?.localName
            if (e.target === doc || name === 'img' || name === 'video' || name === 'svg')
                this.#invalidateLayout()
        }, true)
        doc.fonts?.addEventListener?.('loadingdone', () => this.#invalidateLayout())
    }
    #staticMetrics() {
        const size = this.size
        const viewSize = this.viewSize
        return {
            doc: this.#view?.document,
            index: this.#index,
            size, viewSize,
            pages: Math.round(viewSize / size),
            rtl: this.#rtl, vertical: this.#vertical,
            scale: globalThis.visualViewport?.scale ?? 1,
        }
    }
    #staticPage(snapshot) {
        return Math.floor((Math.abs(this.#columnOffset ?? 0) + snapshot.size / 2) / snapshot.size)
    }
    #staticRangeQuery(snapshot, page) {
        const size = snapshot.rtl ? -snapshot.size : snapshot.size
        const start = page * snapshot.size - size
        return { start, end: start + snapshot.size, mapRect: this.#getRectMapper(snapshot) }
    }
    #cacheKey(snapshot, page, generation) {
        let id = this.#docIds.get(snapshot.doc)
        if (!id) {
            id = ++this.#docId
            this.#docIds.set(snapshot.doc, id)
        }
        return [id, snapshot.index, generation, page, snapshot.size, snapshot.viewSize,
            snapshot.rtl ? 1 : 0, snapshot.vertical ? 1 : 0, snapshot.scale].join('|')
    }
    #validCached(entry, snapshot, page, generation) {
        if (!entry || entry.generation !== generation || entry.doc !== snapshot.doc ||
            entry.index !== snapshot.index || entry.page !== page) return false
        const { range } = entry
        const start = range.startContainer, end = range.endContainer
        if (start.ownerDocument !== snapshot.doc || end.ownerDocument !== snapshot.doc ||
            !start.isConnected || !end.isConnected) return false
        const length = node => node.nodeType === 1 ? node.childNodes.length : node.nodeValue?.length ?? 0
        return range.startOffset >= 0 && range.startOffset <= length(start) &&
            range.endOffset >= 0 && range.endOffset <= length(end)
    }
    #putCache(entry) {
        this.#cache.set(entry.key, entry)
        while (this.#cache.size > PAGE_CACHE_LIMIT)
            this.#cache.delete(this.#cache.keys().next().value)
    }
    #staticRange(snapshot, page) {
        const begin = performance.now()
        const records = this.#mutationObserver?.takeRecords?.()
        if (records?.length) this.#invalidateLayout()
        const generation = this.#cacheGeneration
        const key = this.#cacheKey(snapshot, page, generation)
        let entry = this.#cache.get(key)
        const hit = this.#validCached(entry, snapshot, page, generation)
        if (!hit) {
            this.#cancelPrepare()
            const query = this.#staticRangeQuery(snapshot, page)
            const range = getVisibleRange(snapshot.doc, query.start, query.end, query.mapRect)
            entry = {
                key, doc: snapshot.doc, index: snapshot.index, page, generation,
                range, cfi: null, prepared: false, cost: 0,
            }
            this.#putCache(entry)
        }
        const rangeMs = performance.now() - begin
        let cfiMs = 0
        if (!entry.cfi) {
            const cfiBegin = performance.now()
            const cfi = this.#prepareCFI?.(snapshot.index, entry.range) ?? null
            cfiMs = performance.now() - cfiBegin
            entry.cfi = cfi
        }
        this.lastCacheHit = hit
        this.lastPrepareMs = hit ? entry.cost : 0
        this.lastCacheGeneration = entry.generation
        this.lastCfiMs = cfiMs
        if (this.measureRange) this.rangeMs = rangeMs
        return { entry, range: entry.range.cloneRange(), cfiMs }
    }
    #finishStatic(reason, snapshot, page, range, entry, cfiMs) {
        this.#lastVisibleRange = range
        // don't set new anchor if relocation was to scroll to anchor
        if (reason !== 'selection' && reason !== 'navigation' && reason !== 'anchor')
            this.#anchor = range
        else this.#justAnchored = true
        const index = this.#index
        const detail = {
            reason, range, index, page, pages: snapshot.pages, size: snapshot.size,
            cfi: entry.cfi, cfiMs,
        }
        if (snapshot.pages > 0) {
            this.#header.style.visibility = page > 1 ? 'visible' : 'hidden'
            detail.fraction = (page - 1) / (snapshot.pages - 2)
            detail.size = 1 / (snapshot.pages - 2)
        }
        snapshot.page = page
        this.#lastSnapshot = snapshot
        this.dispatchEvent(new CustomEvent('relocate', { detail }))
        this.#schedulePrepare(page, snapshot)
    }
    #scrollToStatic(page, reason, snapshot) {
        snapshot ??= this.#staticMetrics()
        const { size, viewSize, pages } = snapshot
        const target = Math.max(0, Math.min(pages - 1, page))
        const actual = (this.#rtl ? -1 : 1) * Math.min(Math.max(0, viewSize - size), target * size)
        const current = Math.floor((Math.abs(actual) + size / 2) / size)
        const atStart = this.#adjacentIndex(-1) == null && current <= 1
        const atEnd = this.#adjacentIndex(1) == null && current >= pages - 2
        const { entry, range, cfiMs } = this.#staticRange(snapshot, current)
        const commitBegin = performance.now()
        if (this.#columnOffset !== actual) {
            // The column and annotation plane share one clipped wrapper. A 2D
            // translation changes its paint position without changing layout.
            // No will-change, 3D promotion or extra surface for a whole chapter.
            this.#view.element.style.transform = this.#vertical
                ? `translateY(${-actual}px)` : `translateX(${-actual}px)`
        }
        this.lastCommitMs = performance.now() - commitBegin
        this.#columnOffset = actual
        this.#scrollBounds = [actual, atStart ? 0 : size, atEnd ? 0 : size]
        this.#finishStatic(reason, snapshot, current, range, entry, cfiMs)
        return true
    }
    #schedulePrepare(page, snapshot) {
        if (!this.staticPages || this.scrolled || !this.#view || !snapshot.doc) return
        const generation = this.#cacheGeneration
        if (this.#lastSnapshot !== snapshot) return
        const dir = this.#lastTurnDir || 1
        const desired = new Set([this.#cacheKey(snapshot, page, generation)])
        const targets = []
        for (const offset of [dir, -dir]) {
            const target = page + offset
            if (target < 1 || target > snapshot.pages - 2 || targets.includes(target)) continue
            const key = this.#cacheKey(snapshot, target, generation)
            desired.add(key)
            if (!this.#cache.has(key)) targets.push(target)
        }
        for (const key of this.#cache.keys())
            if (!desired.has(key)) this.#cache.delete(key)
        this.#cancelPrepare()
        if (!targets.length) return
        const token = this.#prepareToken
        const jobs = targets.map(target => ({ page: target, scanner: null, cost: 0 }))
        this.#prepareJobs = jobs
        const valid = () => token === this.#prepareToken && this.#lastSnapshot === snapshot &&
            generation === this.#cacheGeneration && this.#view?.document === snapshot.doc &&
            this.#index === snapshot.index && this.staticPages && !this.scrolled &&
            (globalThis.visualViewport?.scale ?? 1) === snapshot.scale
        const schedule = () => {
            if (!valid()) return
            this.#scheduleIdle(deadline => {
                this.#prepareIdle = null
                if (!valid()) return
                const records = this.#mutationObserver?.takeRecords?.()
                if (records?.length) {
                    this.#invalidateLayout()
                    return
                }
                const job = jobs[0]
                const key = this.#cacheKey(snapshot, job.page, generation)
                if (this.#cache.has(key)) {
                    jobs.shift()
                } else {
                    const begin = performance.now()
                    const remaining = deadline?.timeRemaining?.() ?? PREPARE_SLICE_MS
                    const end = begin + Math.min(PREPARE_SLICE_MS, Math.max(0.5, remaining))
                    if (!job.scanner) {
                        const query = this.#staticRangeQuery(snapshot, job.page)
                        job.scanner = makeVisibleRangeScanner(snapshot.doc, query.start, query.end, query.mapRect)
                    }
                    const range = job.scanner.step(end, PREPARE_SLICE_NODES)
                    job.cost += performance.now() - begin
                    if (!valid()) return
                    if (range) {
                        if (!this.#cache.has(key)) {
                            const cfiBegin = performance.now()
                            const cfi = this.#prepareCFI?.(snapshot.index, range) ?? null
                            job.cost += performance.now() - cfiBegin
                            if (!valid()) return
                            this.#putCache({
                                key, doc: snapshot.doc, index: snapshot.index, page: job.page,
                                generation, range, cfi, prepared: true, cost: job.cost,
                            })
                        }
                        jobs.shift()
                    }
                }
                if (jobs.length) schedule()
                else this.#prepareJobs = []
            })
        }
        schedule()
    }
    #scrollPrev(distance) {
        if (!this.#view) return Promise.resolve({ shouldGo: true, cancelled: false })
        if (this.scrolled) {
            if (this.start > 0) return this.#scrollTo(
                Math.max(0, this.start - (distance ?? this.size)), null, true)
                .then(committed => ({ shouldGo: false, cancelled: !committed }))
            return Promise.resolve({ shouldGo: true, cancelled: false })
        }
        if (this.staticPages) {
            const snapshot = this.#staticMetrics()
            const current = this.#staticPage(snapshot)
            if (this.#adjacentIndex(-1) == null && current <= 1)
                return Promise.resolve({ shouldGo: false, cancelled: false })
            const page = current - 1
            if (page <= 0) return Promise.resolve({ shouldGo: true, cancelled: false })
            return Promise.resolve(this.#scrollToStatic(page, 'page', snapshot)).then(committed => ({
                shouldGo: committed && page <= 0, cancelled: !committed,
            }))
        }
        if (this.atStart) return Promise.resolve({ shouldGo: false, cancelled: false })
        const page = this.page - 1
        // Keep the last real column until the adjacent section is available.
        if (this.staticPages && page <= 0) return Promise.resolve({ shouldGo: true, cancelled: false })
        return this.#scrollToPage(page, 'page', true).then(committed => ({
            shouldGo: committed && page <= 0, cancelled: !committed,
        }))
    }
    #scrollNext(distance) {
        if (!this.#view) return Promise.resolve({ shouldGo: true, cancelled: false })
        if (this.scrolled) {
            if (this.viewSize - this.end > 2) return this.#scrollTo(
                Math.min(this.viewSize, distance ? this.start + distance : this.end), null, true)
                .then(committed => ({ shouldGo: false, cancelled: !committed }))
            return Promise.resolve({ shouldGo: true, cancelled: false })
        }
        if (this.staticPages) {
            const snapshot = this.#staticMetrics()
            const current = this.#staticPage(snapshot)
            if (this.#adjacentIndex(1) == null && current >= snapshot.pages - 2)
                return Promise.resolve({ shouldGo: false, cancelled: false })
            const page = current + 1
            if (page >= snapshot.pages - 1) return Promise.resolve({ shouldGo: true, cancelled: false })
            return Promise.resolve(this.#scrollToStatic(page, 'page', snapshot)).then(committed => ({
                shouldGo: committed && page >= snapshot.pages - 1, cancelled: !committed,
            }))
        }
        if (this.atEnd) return Promise.resolve({ shouldGo: false, cancelled: false })
        const page = this.page + 1
        const pages = this.pages
        if (this.staticPages && page >= pages - 1) return Promise.resolve({ shouldGo: true, cancelled: false })
        return this.#scrollToPage(page, 'page', true).then(committed => ({
            shouldGo: committed && page >= pages - 1, cancelled: !committed,
        }))
    }
    get atStart() {
        return this.#adjacentIndex(-1) == null && this.page <= 1
    }
    get atEnd() {
        return this.#adjacentIndex(1) == null && this.page >= this.pages - 2
    }
    #adjacentIndex(dir) {
        for (let index = this.#index + dir; this.#canGoToIndex(index); index += dir)
            if (this.sections[index]?.linear !== 'no') return index
    }
    async #turnPage(dir, distance) {
        if (this.#locked) return false
        this.#locked = true
        try {
            const prev = dir === -1
            this.#lastTurnDir = dir
            const epoch = this.#layoutEpoch
            const requestedMode = document.hidden ? 'none' : (this.getAttribute('turn-mode') || 'slide')
            const coverMode = requestedMode === 'cover' && !this.staticPages && !this.scrolled
            let coverReady = false
            let fromScroll = 0
            if (coverMode) {
                // Prepare the outgoing page before the engine can unload or
                // replace the current section. A chapter boundary uses a cut
                // below; it never pretends to be a same-page cover transition.
                coverReady = await this.#prepareCover()
                fromScroll = this.#container[this.scrollProp]
            }
            const result = await (prev ? this.#scrollPrev(distance) : this.#scrollNext(distance))
            if (!result || result.cancelled) {
                if (coverReady) this.#hideGhost()
                return false
            }
            // A render or another scroll may have superseded this animation.
            // Never cross a chapter boundary from a cancelled/stale turn.
            if (result.shouldGo) {
                if (this.#layoutEpoch === epoch) {
                    if (coverReady) this.#hideGhost()
                    await this.#goTo({
                        index: this.#adjacentIndex(dir),
                        anchor: prev ? () => 1 : () => 0,
                    })
                } else if (coverReady) this.#hideGhost()
                return true
            }
            if (coverReady) {
                if (this.#layoutEpoch !== epoch || document.hidden ||
                    this.getAttribute('turn-mode') !== 'cover') {
                    this.#hideGhost()
                    return false
                }
                if (!await this.#animateCover(fromScroll, epoch)) return false
            }
            return true
        } finally {
            this.#locked = false
        }
    }
    prev(distance) {
        return this.#turnPage(-1, distance)
    }
    next(distance) {
        return this.#turnPage(1, distance)
    }
    prevSection() {
        return this.goTo({ index: this.#adjacentIndex(-1) })
    }
    nextSection() {
        return this.goTo({ index: this.#adjacentIndex(1) })
    }
    firstSection() {
        const index = this.sections.findIndex(section => section.linear !== 'no')
        return this.goTo({ index })
    }
    lastSection() {
        const index = this.sections.findLastIndex(section => section.linear !== 'no')
        return this.goTo({ index })
    }
    getContents() {
        if (this.#view) return [{
            index: this.#index,
            overlayer: this.#view.overlayer,
            doc: this.#view.document,
        }]
        return []
    }
    #applyStylesTo(doc, styles) {
        const $$styles = this.#styleMap.get(doc)
        if (!$$styles) return
        const [$beforeStyle, $style] = $$styles
        if (Array.isArray(styles)) {
            const [beforeStyle, style] = styles
            $beforeStyle.textContent = beforeStyle
            $style.textContent = style
        } else $style.textContent = styles
    }
    setStyles(styles) {
        this.#styles = styles
        // Reader typography/colors changed: any cached old-page render is stale.
        this.#destroyGhost()
        this.#applyStylesTo(this.#view?.document, styles)
        if (!this.#styleMap.get(this.#view?.document)) return

        // NOTE: needs `requestAnimationFrame` in Chromium
        requestAnimationFrame(() =>
            this.#background.style.background = getBackground(this.#view.document))

        // needed because the resize observer doesn't work in Firefox
        this.#view?.document?.fonts?.ready?.then(() => this.#view.expand())
    }
    focusView() {
        this.#view.document.defaultView.focus()
    }
    destroy() {
        this.#observer.unobserve(this)
        this.#cancelScrollAnimation()
        this.#destroyGhost()
        this.#cancelPrepare()
        this.#mutationObserver?.disconnect()
        this.#mutationObserver = null
        globalThis.visualViewport?.removeEventListener('resize', this.#viewportChanged)
        this.#mediaQuery.removeEventListener('change', this.#mediaQueryListener)
        this.#view.destroy()
        this.#view = null
        this.sections[this.#index]?.unload?.()
    }
}

customElements.define('foliate-paginator', Paginator)
