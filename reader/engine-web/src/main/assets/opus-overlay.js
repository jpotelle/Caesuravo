// Read one EPUB spine item's media overlay without starting Foliate's audio player.
// The native reader verifies the Ogg identification packet before accepting this index.
const SMIL = 'http://www.w3.org/ns/SMIL'
const hidden = 'script, style, rt, [hidden], [aria-hidden="true"], [role="doc-noteref"], [epub\\:type~="noteref"]'

function clockMs(value) {
    if (value == null) return null
    const clock = /^(?:(\d+):)?([0-5]\d):([0-5]\d(?:\.\d+)?)$/.exec(value.trim())
    const count = /^(\d+(?:\.\d+)?)(h|min|s|ms)?$/.exec(value.trim())
    let ms
    if (clock) ms = ((Number(clock[1] ?? 0) * 60 + Number(clock[2])) * 60 + Number(clock[3])) * 1000
    else if (count) ms = Number(count[1]) * ({ h: 3600000, min: 60000, s: 1000, ms: 1 }[count[2] ?? 's'])
    const rounded = Math.round(ms)
    return Number.isSafeInteger(rounded) ? rounded : null
}

// Resolve against the SMIL file, rejecting absolute references and paths that leave the archive.
function entryPath(base, ref) {
    if (!ref || /[\\?#\u0000-\u001f]/.test(ref) || ref.startsWith('/') || /^[^/]*:/.test(ref)) return null
    const parts = base.split('/').slice(0, -1)
    for (const raw of ref.split('/')) {
        const part = decodeURIComponent(raw)
        if (part === '.') continue
        if (part === '..') {
            if (!parts.length) return null
            parts.pop()
        } else {
            if (!part || /[\\/:?#\u0000]/.test(part)) return null
            parts.push(part)
        }
    }
    return parts.join('/')
}

export function targetRange(doc, element) {
    if (!element || element.closest(hidden) || element.querySelector(hidden)) return null
    const walker = doc.createTreeWalker(element, NodeFilter.SHOW_TEXT)
    let first, last
    for (let node; (node = walker.nextNode());) {
        if (!node.data.trim()) continue
        first ??= node
        last = node
    }
    if (!first) return null
    const range = doc.createRange()
    range.setStart(first, first.data.length - first.data.trimStart().length)
    range.setEnd(last, last.data.trimEnd().length)
    return range
}

export async function indexOpusSection(reader, index, paragraphSelector, divParagraphBlocks) {
    const book = reader?.book
    const section = book?.sections?.[index]
    const overlay = section?.mediaOverlay
    if (!Number.isInteger(index) || section?.linear === 'no' || overlay?.mediaType !== 'application/smil+xml')
        return null

    try {
        const source = await book.loadText(overlay.href)
        if (!source) return null
        const smil = new DOMParser().parseFromString(source, 'application/xml')
        const root = smil.documentElement
        if (root.namespaceURI !== SMIL || root.localName !== 'smil' || root.getAttribute('version') !== '3.0')
            return null
        const bodies = Array.from(root.children).filter(el => el.namespaceURI === SMIL && el.localName === 'body')
        if (bodies.length !== 1) return null
        // Follow sequential containers in document order. Never drop an unsupported branch.
        const pars = []
        const walker = smil.createTreeWalker(bodies[0], NodeFilter.SHOW_ELEMENT, {
            acceptNode: el => el.parentNode.localName === 'par' ? NodeFilter.FILTER_REJECT : NodeFilter.FILTER_ACCEPT,
        })
        for (let el; (el = walker.nextNode());) {
            if (el.namespaceURI !== SMIL) return null
            if (el.localName === 'par') pars.push(el)
            else if (el.localName !== 'seq') return null
        }
        if (!pars.length) return null

        const audio = new Set(book.resources.manifest.filter(item =>
            /^audio\/(?:ogg|opus)(?:\s*;\s*codecs\s*=\s*(?:opus|"opus"))?$/i.test(item.mediaType?.trim())
        ).map(item => item.href))
        if (!audio.size) return null
        const doc = await section.createDocument()
        if (!doc?.body || doc.querySelector('parsererror')) return null
        const divs = divParagraphBlocks(doc.body)
        const clips = []
        const ends = new Map()
        const targets = new Set()
        let previousBlock, previousEnd, hasProse = false
        for (const par of pars) {
            const [text, sound] = par.children
            if (par.children.length !== 2 || text.childElementCount || sound.childElementCount ||
                text.namespaceURI !== SMIL || text.localName !== 'text' ||
                sound.namespaceURI !== SMIL || sound.localName !== 'audio') return null
            const [href, hash, extra] = (text.getAttribute('src') ?? '').split('#')
            if (!hash || extra != null || entryPath(overlay.href, href) !== section.id) return null
            const targetId = decodeURIComponent(hash)
            const target = doc.getElementById(targetId)
            const range = targetRange(doc, target)
            if (!range || !doc.body.contains(target) || targets.has(target) ||
                previousEnd?.comparePoint(range.startContainer, range.startOffset) < 0) return null
            targets.add(target)

            const audioEntry = entryPath(overlay.href, sound.getAttribute('src'))
            const startMs = clockMs(sound.getAttribute('clipBegin') ?? '0')
            const endMs = clockMs(sound.getAttribute('clipEnd'))
            if (!audio.has(audioEntry) || startMs == null || endMs == null ||
                endMs <= startMs || startMs < (ends.get(audioEntry) ?? 0)) return null
            ends.set(audioEntry, endMs)

            // Keep separator audio in sequence without giving it its own paragraph or cue.
            const decorative = !/[\p{L}\p{N}]/u.test(range.toString())
            const div = target.closest('div')
            const block = target.closest(paragraphSelector) ?? (divs.has(div) ? div : null)
            const paragraphBefore = !decorative && hasProse && previousBlock !== block
            if (!decorative) {
                previousBlock = block
                hasProse = true
            }
            const start = range.cloneRange()
            start.collapse(true)
            range.collapse(false)
            previousEnd = range
            clips.push({ targetId, audioEntry, startMs, endMs, decorative, paragraphBefore,
                startCfi: reader.getCFI(index, start), endCfi: reader.getCFI(index, range) })
        }
        // A partial overlay must not silently skip unrecorded prose.
        const prose = doc.createTreeWalker(doc.body, NodeFilter.SHOW_TEXT)
        for (let node; (node = prose.nextNode());) {
            if (!/[\p{L}\p{N}]/u.test(node.data) || node.parentElement.closest(hidden)) continue
            let parent = node.parentElement
            while (parent && !targets.has(parent)) parent = parent.parentElement
            if (!parent) return null
        }
        return hasProse ? { sectionIndex: index, clips } : null
    } catch {
        // Missing ZIP entries, malformed escapes or unresolvable CFIs leave TTS available.
        return null
    }
}
