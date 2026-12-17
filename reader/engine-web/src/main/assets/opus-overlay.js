// Read one EPUB spine item's media overlay without starting Foliate's audio player.
// The native reader verifies the Ogg identification packet before accepting this index.
const SMIL = 'http://www.w3.org/ns/SMIL'
const hidden = 'script, style, rt, [hidden], [aria-hidden="true"], [role="doc-noteref"], [epub\\:type~="noteref"]'

// ChapterReview v1 uses direct body children. Abogen rebuilds the XHTML,
// retaining only the review row IDs and classes. Never interpret a bare
// "review-silent" class in an unrelated book as permission to skip prose.
export function chapterReviewSilence(doc) {
    const silent = new Set()
    const body = doc.body
    if (body.getAttribute('data-chapter-review') === '1') {
        for (const row of body.querySelectorAll('[data-cr-silent="1"]')) {
            if (row.parentElement === body && /^(p|h[1-3])$/.test(row.localName)) silent.add(row)
        }
    } else if (!body.hasAttribute('data-chapter-review')) {
        for (const section of body.querySelectorAll('section[id^="chapter-"]')) {
            if (section.parentElement !== body || !/^chapter-\d+$/.test(section.id) ||
                !section.querySelector('.chunk-group[id^="review-"][data-group] > span.chunk[id]')) continue
            for (const row of section.querySelectorAll('.review-silent')) {
                if (row.parentElement === section && /^review-\d+$/.test(row.id) &&
                    /^(p|h[1-3])$/.test(row.localName)) silent.add(row)
            }
        }
    }
    return silent
}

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

// Read only the package document already in memory. A missing or ambiguous
// future duration suppresses the book estimate without affecting playback.
const laterAudioByBook = new WeakMap()
function laterAudioMs(book, index) {
    if (laterAudioByBook.has(book)) return laterAudioByBook.get(book)[index]
    const later = []
    laterAudioByBook.set(book, later)
    const opf = book.resources?.opf
    if (!opf) return
    const durations = new Map()
    for (const meta of opf.getElementsByTagNameNS('*', 'meta')) {
        if (meta.getAttribute('property') !== 'media:duration') continue
        const ref = meta.getAttribute('refines')
        if (!ref?.startsWith('#')) continue
        const id = ref.slice(1)
        durations.set(id, durations.has(id) ? null : clockMs(meta.textContent))
    }
    const seen = new Set()
    let total = 0
    for (let i = book.sections.length - 1; i >= 0; i--) {
        const section = book.sections[i]
        if (section.linear === 'no') continue
        const overlay = section.mediaOverlay
        if (!overlay || overlay.mediaType !== 'application/smil+xml' || seen.has(overlay.id)) break
        if (total > 0) later[i] = total
        const ms = durations.get(overlay.id)
        if (!(ms > 0) || !Number.isSafeInteger(total + ms)) break
        seen.add(overlay.id)
        total += ms
    }
    return later[index]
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

export async function indexOpusSection(reader, index, paragraphSelector, divParagraphBlocks, report = null, { liveRanges = false } = {}) {
    const book = reader?.book
    const section = book?.sections?.[index]
    const overlay = section?.mediaOverlay
    if (!Number.isInteger(index) || section?.linear === 'no' || overlay?.mediaType !== 'application/smil+xml')
        return null
    // Why a section that has an overlay falls back to Android TTS. Sections without one are not reported.
    const reject = reason => {
        report?.(`section ${index}: ${reason}`)
        return null
    }

    try {
        const source = await book.loadText(overlay.href)
        if (!source) return reject('SMIL file is empty or missing')
        const smil = new DOMParser().parseFromString(source, 'application/xml')
        const root = smil.documentElement
        if (root.namespaceURI !== SMIL || root.localName !== 'smil' || root.getAttribute('version') !== '3.0')
            return reject('SMIL is not a version 3.0 document in the EPUB 3 namespace')
        const bodies = Array.from(root.children).filter(el => el.namespaceURI === SMIL && el.localName === 'body')
        if (bodies.length !== 1) return reject('SMIL must contain exactly one body')
        // Follow sequential containers in document order. Never drop an unsupported branch.
        const pars = []
        const walker = smil.createTreeWalker(bodies[0], NodeFilter.SHOW_ELEMENT, {
            acceptNode: el => el.parentNode.localName === 'par' ? NodeFilter.FILTER_REJECT : NodeFilter.FILTER_ACCEPT,
        })
        for (let el; (el = walker.nextNode());) {
            if (el.namespaceURI !== SMIL) return reject('SMIL element outside the SMIL namespace')
            if (el.localName === 'par') pars.push(el)
            else if (el.localName !== 'seq') return reject(`unsupported SMIL element <${el.localName}>`)
        }
        if (!pars.length) return reject('SMIL has no par elements')

        const audio = new Set(book.resources.manifest.filter(item =>
            /^audio\/(?:ogg|opus)(?:\s*;\s*codecs\s*=\s*(?:opus|"opus"))?$/i.test(item.mediaType?.trim())
        ).map(item => item.href))
        if (!audio.size) return reject('manifest declares no audio/ogg or audio/opus resource')
        const doc = await section.createDocument()
        if (!doc?.body || doc.querySelector('parsererror')) return reject('section document is unreadable')
        const divs = divParagraphBlocks(doc.body)
        const cfiBatch = new WeakMap()
        const clips = []
        const ends = new Map()
        const targets = new Set()
        let previousBlock, previousEnd, hasProse = false
        for (const par of pars) {
            const [text, sound] = par.children
            if (par.children.length !== 2 || text.childElementCount || sound.childElementCount ||
                text.namespaceURI !== SMIL || text.localName !== 'text' ||
                sound.namespaceURI !== SMIL || sound.localName !== 'audio')
                return reject(`par ${par.getAttribute('id') ?? '?'} is not exactly one text and one audio`)
            const [href, hash, extra] = (text.getAttribute('src') ?? '').split('#')
            if (!hash || extra != null || entryPath(overlay.href, href) !== section.id)
                return reject(`text reference does not address this section: ${text.getAttribute('src')}`)
            const targetId = decodeURIComponent(hash)
            const target = doc.getElementById(targetId)
            const range = targetRange(doc, target)
            if (!range || !doc.body.contains(target) || targets.has(target) ||
                previousEnd?.comparePoint(range.startContainer, range.startOffset) < 0)
                return reject(`target #${targetId} is missing, hidden, textless, repeated or out of order`)
            targets.add(target)

            const audioEntry = entryPath(overlay.href, sound.getAttribute('src'))
            const startMs = clockMs(sound.getAttribute('clipBegin') ?? '0')
            const endMs = clockMs(sound.getAttribute('clipEnd'))
            if (!audio.has(audioEntry) || startMs == null || endMs == null ||
                endMs <= startMs || startMs < (ends.get(audioEntry) ?? 0))
                return reject(`audio ${sound.getAttribute('src')} is undeclared, not Ogg/Opus, or has invalid or overlapping times`)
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
            const clip = { targetId, audioEntry, startMs, endMs, decorative, paragraphBefore }
            // Playback calculates both CFIs on the displayed document. Only the
            // standalone inspection API needs locations from this detached copy.
            if (!liveRanges) {
                const start = range.cloneRange()
                start.collapse(true)
                clip.startCfi = reader.getCFI(index, start, cfiBatch)
            }
            range.collapse(false)
            previousEnd = range
            if (!liveRanges) clip.endCfi = reader.getCFI(index, range, cfiBatch)
            clips.push(clip)
        }
        // Only explicitly silent rows may have prose without an audio target.
        // A conflicting timed row must fall back to the filtered TTS text.
        const silent = chapterReviewSilence(doc)
        const prose = doc.createTreeWalker(doc.body, NodeFilter.SHOW_TEXT)
        for (let node; (node = prose.nextNode());) {
            if (node.parentElement.closest(hidden)) continue
            let timed = false, excluded = false
            for (let parent = node.parentElement; parent; parent = parent.parentElement) {
                timed ||= targets.has(parent)
                excluded ||= silent.has(parent)
            }
            if (excluded && timed) return reject('audio targets a silent ChapterReview paragraph')
            if (!excluded && !timed && /[\p{L}\p{N}]/u.test(node.data)) return reject(`prose outside the timed targets: ${node.data.trim().slice(0, 40)}`)
        }
        if (!hasProse) return reject('no spoken text')
        const result = { sectionIndex: index, clips }
        const later = laterAudioMs(book, index)
        if (later != null) result.laterAudioMs = later
        return result
    } catch (error) {
        // Missing ZIP entries, malformed escapes or unresolvable CFIs leave TTS available.
        return reject(`unreadable overlay: ${error}`)
    }
}
