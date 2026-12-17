import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { test } from 'node:test'
import vm from 'node:vm'
import { JSDOM } from 'jsdom'

const assets = new URL('../src/main/assets/', import.meta.url)
const source = name => readFile(new URL(name, assets), 'utf8')
const moduleUrl = code => 'data:text/javascript;base64,' + Buffer.from(code).toString('base64')
const { DOMParser, NodeFilter } = new JSDOM('').window
Object.assign(globalThis, { DOMParser, NodeFilter })
const cfiUrl = moduleUrl(await source('foliate/epubcfi.js'))
const cfi = await import(cfiUrl)
const { EPUB } = await import(moduleUrl((await source('foliate/epub.js')).replace('./epubcfi.js', cfiUrl)))
const { chapterReviewSilence, indexOpusSection, targetRange } = await import(moduleUrl(await source('opus-overlay.js')))
const bridge = await source('bridge.js')
const policy = bridge.slice(bridge.indexOf('const speechParagraphBlockSelector'), bridge.indexOf('function speechTextWithoutAbbreviationStops'))
const query = bridge.slice(bridge.indexOf('async function opusNarration('), bridge.indexOf('const MaxChapterWordKinds'))

const body = '<p><span id="a">First. Still first.</span> <span id="b">Second.</span></p>' +
    '<div id="rule">-----</div><p><span id="c">Next <i>paragraph</i>.</span></p>'
function par(id, begin, end, file = '../audio/voice%201.ogg') {
    return '<par><text src="../text/ch.xhtml#' + id + '"/><audio src="' + file +
        '" clipBegin="' + begin + '" clipEnd="' + end + '"/></par>'
}
const sequence = par('a', '00:01:01.250', '62s') + par('b', '62000ms', '01:03') +
    par('rule', '63', '63.5') + par('c', '64s', '65s')

async function fixture({ html = body, timing = sequence, mime = 'audio/ogg; codecs=opus', overlay = true, opf = text => text } = {}) {
    const files = {
        'META-INF/container.xml': '<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles>' +
            '<rootfile full-path="OPS/package.opf" media-type="application/oebps-package+xml"/></rootfiles></container>',
        'OPS/package.opf': '<package xmlns="http://www.idpf.org/2007/opf" version="3.0">' +
            '<metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>Demo</dc:title></metadata><manifest>' +
            '<item id="ch" href="text/ch.xhtml" media-type="application/xhtml+xml"' + (overlay ? ' media-overlay="mo"' : '') + '/>' +
            '<item id="mo" href="smil/ch.smil" media-type="application/smil+xml"/>' +
            '<item id="sound" href="audio/voice%201.ogg" media-type="' + mime + '"/>' +
            '<item id="second" href="audio/other.opus" media-type="audio/opus"/>' +
            '</manifest><spine><itemref idref="ch"/></spine></package>',
        'OPS/text/ch.xhtml': '<html xmlns="http://www.w3.org/1999/xhtml"><body>' + html + '</body></html>',
        'OPS/smil/ch.smil': '<smil xmlns="http://www.w3.org/ns/SMIL" version="3.0"><body><seq>' + timing + '</seq></body></smil>',
    }
    files['OPS/package.opf'] = opf(files['OPS/package.opf'])
    const book = await new EPUB({ loadText: href => files[href], getSize: href => files[href]?.length }).init()
    const reader = { book, getCFI: (index, range) => cfi.joinIndir(book.sections[index].cfi, cfi.fromRange(range)) }
    const replies = []
    const logs = []
    const context = vm.createContext({
        chapterReviewSilence, indexOpusSection, targetRange, EpubCFI: cfi, speech: { sentences: new Map() }, view: reader, fixedLayout: false, currentContent: () => ({ index: 0 }),
        post: (type, value) => (type === 'log' ? logs : replies).push({ type, ...value }),
    })
    vm.runInContext(policy + query + playback, context)
    async function inspect(index = null) {
        await context.opusNarration(7, index)
        const reply = replies.shift()
        assert.equal(reply.type, 'reply')
        assert.equal(reply.requestId, 7)
        return reply.overlay
    }
    return { book, context, inspect, logs }
}

test('the reader bridge returns Opus clips in SMIL order with resolvable text boundaries', async () => {
    const { book, inspect } = await fixture()
    const { clips, sectionIndex } = await inspect()
    assert.equal(sectionIndex, 0)
    assert.deepEqual(clips.map(c => [c.startMs, c.endMs]), [[61250, 62000], [62000, 63000], [63000, 63500], [64000, 65000]])
    assert.deepEqual(clips.map(c => c.paragraphBefore), [false, false, false, true])
    assert.deepEqual(clips.map(c => c.decorative), [false, false, true, false])
    const doc = await book.sections[0].createDocument()
    for (const clip of clips) {
        assert.equal(clip.audioEntry, 'OPS/audio/voice 1.ogg')
        for (const point of [clip.startCfi, clip.endCfi]) {
            const resolved = book.resolveCFI(point)
            assert.equal(resolved.index, 0)
            assert.ok(doc.getElementById(clip.targetId).contains(resolved.anchor(doc).startContainer))
        }
    }
})

test('spacing, inline wrappers and archived hidden text cannot create extra stops', async () => {
    const html = '<section><span id="a">A</span></section><div> </div><section><b id="b">B</b></section>' +
        '<pre hidden="hidden">Original text</pre><div role="paragraph" id="c">C</div>'
    const timing = par('a', '0', '1') + par('b', '1', '2') + par('c', '2', '3')
    const { inspect } = await fixture({ html, timing, mime: 'audio/ogg' })
    assert.deepEqual((await inspect(0)).clips.map(c => c.paragraphBefore), [false, false, true])
})

test('ordinary EPUB, non-Opus declarations, PDF and stale reader fall back without navigation', async () => {
    for (const options of [{ overlay: false }, { mime: 'audio/mpeg' }, { mime: 'audio/ogg; codecs=vorbis' }]) {
        assert.equal(await (await fixture(options)).inspect(), null)
    }
    const { context, inspect } = await fixture()
    assert.equal(await inspect(1), null)
    context.fixedLayout = true
    assert.equal(await inspect(), null)
    context.fixedLayout = false
    const pending = inspect()
    context.view = null
    assert.equal(await pending, null)
})

test('a second recording may restart at zero and nested sequences preserve document order', async () => {
    const html = '<h1 id="title">Title</h1><p id="body">Story.</p>'
    const timing = par('title', '10s', '12s') + '<seq>' +
        par('body', '0', '1.4s', '../audio/other.opus').replace(' clipBegin="0"', '') + '</seq>'
    const { inspect } = await fixture({ html, timing })
    const { clips } = await inspect()
    assert.equal(clips[1].audioEntry, 'OPS/audio/other.opus')
    assert.equal(clips[1].startMs, 0)
    assert.equal(clips[1].paragraphBefore, true)
})

test('one broken pair rejects the entire section instead of skipping text', async () => {
    for (const [original, replacement] of [
        ['62s', '01:60'], ['62s', '62.001s'], ['62s', 'bad'], ['62s', '61.25'],
        ['#a', '#missing'], ['#b', '#a'], ['ch.xhtml', 'other.xhtml'],
        ['../audio/', 'https://example.org/'], ['../audio/', '../../../OPS/audio/'],
        ['voice%201', 'absent'], ['%20', '%ZZ'], ['</par>', ''], ['</par>', '</par><audio/>'],
    ]) {
        const { inspect } = await fixture({ timing: sequence.replace(original, replacement) })
        assert.equal(await inspect(), null, replacement)
    }
    const { inspect } = await fixture({ html: body + '<p>Unrecorded prose.</p>' })
    assert.equal(await inspect(), null)
})

const playback = bridge.slice(bridge.indexOf('async function speechOverlay('), bridge.indexOf('// [fromCfi] starts reading'))

test('a section that falls back to Android TTS reports why, and a clean section reports nothing', async () => {
    const clean = await fixture()
    assert.ok(await clean.inspect())
    assert.deepEqual(clean.logs, [])
    for (const [options, reason] of [
        [{ timing: sequence.replace('#a', '#missing') }, /#missing is missing/],
        [{ html: body + '<p>Unrecorded prose.</p>' }, /Unrecorded prose/],
        [{ timing: sequence.replace('62s', 'bad') }, /invalid or overlapping times/],
        [{ mime: 'audio/mpeg' }, /undeclared, not Ogg\/Opus/],
    ]) {
        const { inspect, logs } = await fixture(options)
        assert.equal(await inspect(), null)
        assert.equal(logs.length, 1)
        assert.equal(logs[0].step, 'opusFallback')
        assert.match(logs[0].message, reason)
        assert.match(logs[0].message, /^section 0: /)
    }
    const smil2 = await fixture({ })
    smil2.book.sections[0].mediaOverlay.href = 'smil/missing.smil'
    assert.equal(await smil2.inspect(), null)
    assert.match(smil2.logs[0].message, /SMIL/)
})

test('recorded highlighting and replay use whole timed targets across sentence and inline boundaries', async () => {
    const { book, context, inspect } = await fixture()
    const { clips } = await inspect()
    const doc = await book.sections[0].createDocument()
    context.speech.furthestCfi = clips[3].endCfi
    const start = book.resolveCFI(clips[0].endCfi).anchor(doc)
    const overlay = await context.speechOverlay(doc, 0, start, true, () => true)
    assert.equal(overlay.first, 0)
    assert.equal(overlay.clips[0].mayAdvanceFurthest, false)
    assert.equal(overlay.clips[3].mayAdvanceFurthest, true)
    assert.equal(context.speech.sentences.get('opus:0:0').range.toString(), 'First. Still first.')
    assert.equal(context.speech.sentences.get('opus:0:3').range.toString(), 'Next paragraph.')
    const second = book.resolveCFI(clips[1].startCfi).anchor(doc)
    assert.equal((await context.speechOverlay(doc, 0, second, true, () => true)).first, 1)
})

test('a resume point in whitespace between targets starts the next target, not Android TTS', async () => {
    const { book, context } = await fixture()
    const doc = await book.sections[0].createDocument()
    const gap = doc.getElementById('a').nextSibling
    assert.equal(gap.nodeValue, ' ')
    const point = doc.createRange()
    point.setStart(gap, 1)
    point.collapse(true)
    assert.equal((await context.speechOverlay(doc, 0, point, true, () => true)).first, 1)
    const text = doc.createRange()
    text.setStart(doc.getElementById('a').firstChild, 3)
    text.collapse(true)
    assert.equal((await context.speechOverlay(doc, 0, text, true, () => true)).first, 0)
    const prose = book.sections[0].createDocument ? await book.sections[0].createDocument() : doc
    const before = prose.createRange()
    before.setStart(prose.body, 0)
    before.collapse(true)
    assert.equal((await context.speechOverlay(prose, 0, before, true, () => true)).first, 0)
})

test('a canceled recording lookup cannot install stale highlight ranges', async () => {
    const { book, context } = await fixture()
    const doc = await book.sections[0].createDocument()
    assert.equal(await context.speechOverlay(doc, 0, null, false, () => false), null)
    assert.equal(context.speech.sentences.size, 0)
})

test('recorded highlighting can return to a previous page without adding navigation history', async () => {
    const { book, context } = await fixture()
    const doc = await book.sections[0].createDocument()
    const jumps = []
    const overlayer = { add: () => {} }
    Object.assign(context, {
        clearSpeechMark: () => {}, SpeechMarkKey: 'speech', speechNavigationDepth: 0,
    })
    context.speech.index = 0
    context.view.renderer = {
        getContents: () => [{ index: 0, doc, overlayer }],
        goTo: async ({ anchor }) => jumps.push(anchor().toString()),
    }
    context.view.lastLocation = { range: doc.createRange() }
    context.view.lastLocation.range.selectNodeContents(doc.getElementById('c'))
    await context.speechOverlay(doc, 0, null, false, () => true)
    vm.runInContext(bridge.slice(bridge.indexOf('async function markSpeech('), bridge.indexOf('function clearSpeechMark()')), context)
    await context.markSpeech('opus:0:0', 0, 1)
    assert.deepEqual(jumps, ['First. Still first.'])
    assert.equal(context.speechNavigationDepth, 0)
})

test('playback generates each timing boundary only once on the live document', async () => {
    const { book, context, inspect } = await fixture()
    const expected = await inspect()
    const doc = await book.sections[0].createDocument()
    const reader = context.view
    const original = reader.getCFI
    let calls = 0
    const batches = new Set()
    reader.getCFI = (index, range, batch) => {
        assert.equal(range.startContainer.ownerDocument, doc)
        calls++
        batches.add(batch)
        return cfi.joinIndir(book.sections[index].cfi, cfi.fromRange(range, undefined, batch))
    }
    const result = await context.speechOverlay(doc, 0, null, false, () => true)
    assert.equal(calls, 2 * expected.clips.length)
    assert.equal(batches.size, 1)
    assert.ok(!batches.has(undefined))
    for (const [i, clip] of result.clips.entries()) {
        assert.equal(clip.startCfi, expected.clips[i].startCfi)
        assert.equal(clip.endCfi, expected.clips[i].endCfi)
    }
    reader.getCFI = original
})

const multipleSections = xml => xml.replace('</metadata>',
        '<meta property="media:duration">14:00:00</meta>' +
        '<meta property="media:duration" refines="#mo">3.25s</meta>' +
        '<meta property="media:duration" refines="#mo2">01:02:03.500</meta>' +
        '<meta property="media:duration" refines="#mo3">4min</meta></metadata>')
        .replace('</manifest>', '<item id="later" href="later.xhtml" media-type="application/xhtml+xml" media-overlay="mo2"/>' +
            '<item id="end" href="end.xhtml" media-type="application/xhtml+xml" media-overlay="mo3"/>' +
            '<item id="extra" href="extra.xhtml" media-type="application/xhtml+xml"/>' +
            '<item id="mo2" href="later.smil" media-type="application/smil+xml"/>' +
            '<item id="mo3" href="end.smil" media-type="application/smil+xml"/></manifest>')
        .replace('</spine>', '<itemref idref="later"/><itemref idref="extra" linear="no"/><itemref idref="end"/></spine>')

test('book time uses future linear overlay durations without fetching their audio or SMIL', async () => {
    const opf = multipleSections
    const demo = await fixture({ opf })
    assert.equal((await demo.inspect(0)).laterAudioMs, 3963500)
    assert.equal((await demo.inspect(0)).laterAudioMs, 3963500)
    for (const change of [
        xml => xml.replace('01:02:03.500', 'unknown'),
        xml => xml.replace('linear="no"', 'linear="yes"'),
        xml => xml.replace('refines="#mo3"', 'refines="#mo2"'),
        xml => xml.replace('media-overlay="mo2"', 'media-overlay="mo3"'),
    ]) {
        const incomplete = await fixture({ opf: xml => change(opf(xml)) })
        const section = await incomplete.inspect(0)
        assert.equal(section.laterAudioMs, undefined)
        assert.equal(section.clips.length, 4)
    }
})

test('the live overlay for a resumed page matches the native playback fixture', async () => {
    const { book, context, inspect } = await fixture({ opf: multipleSections })
    const { clips } = await inspect()
    const doc = await book.sections[0].createDocument()
    context.speech.furthestCfi = clips.at(-1).endCfi
    const start = book.resolveCFI(clips[1].startCfi).anchor(doc)
    const overlay = await context.speechOverlay(doc, 0, start, true, () => true)
    const reply = { sectionIndex: 0, overlay }
    const path = new URL('../src/test/resources/resumed-overlay.json', import.meta.url)
    assert.deepEqual(JSON.parse(JSON.stringify(reply)), JSON.parse(await readFile(path, 'utf8')))
})

const reviewed = '<section id="chapter-0001"><h1 id="review-0" class="review-silent">Dedication</h1>' +
    '<p class="review-silent" id="review-1">For <em>the reader</em>.</p>' +
    '<p id="review-2" class="chunk-group" data-group="p0"><span id="a" class="chunk">Start.</span></p>' +
    '<p id="review-3" class="review-silent">A silent aside.</p>' +
    '<p id="review-4" class="chunk-group" data-group="p1"><span id="b" class="chunk">Finish.</span></p>' +
    '<h1 id="review-5" class="review-silent">Index</h1></section>'
const reviewedTiming = par('a', '0', '1') + par('b', '1', '2')

test('Abogen retains both Opus clips and resumes from an intentionally silent passage', async () => {
    const { book, context, inspect, logs } = await fixture({ html: reviewed, timing: reviewedTiming })
    const result = await inspect()
    assert.deepEqual(result.clips.map(c => c.targetId), ['a', 'b'])
    const doc = await book.sections[0].createDocument()
    for (const [id, ordinal] of [['review-0', 0], ['review-1', 0], ['review-3', 1]]) {
        const point = doc.createRange()
        point.setStart(doc.getElementById(id).firstChild, 1)
        point.collapse(true)
        const overlay = await context.speechOverlay(doc, 0, point, true, () => true)
        assert.equal(overlay.first, ordinal)
        assert.equal(overlay.clips[ordinal].text, ordinal ? 'Finish.' : 'Start.')
    }
    assert.deepEqual(logs, [])
})

test('unmarked gaps, unrelated CSS and clips on silent text still invalidate the recording', async () => {
    for (const [html, timing] of [
        [reviewed + '<p>Missing recording.</p>', reviewedTiming],
        [reviewed.replace('review-1', 'other'), reviewedTiming],
        [reviewed.replace('chapter-0001', 'other'), reviewedTiming],
        [reviewed, par('review-0', '0', '1') + par('a', '1', '2') + par('b', '2', '3')],
        [reviewed, par('a', '0', '1')],
    ]) {
        const { inspect, logs } = await fixture({ html, timing })
        assert.equal(await inspect(), null)
        assert.equal(logs.length, 1)
    }
})

test('Abogen TTS fallback speaks missing prose but keeps explicitly silent rows out', async () => {
    const { book, inspect } = await fixture({ html: reviewed, timing: par('a', '0', '1') })
    assert.equal(await inspect(), null)
    const doc = await book.sections[0].createDocument()
    const context = vm.createContext({
        NodeFilter, chapterReviewSilence, fixedLayout: false, view: { getCFI: () => 'epubcfi(test)' },
        segmenterFor: () => new Intl.Segmenter('en', { granularity: 'sentence' }),
    })
    vm.runInContext(bridge.slice(bridge.indexOf('const speech ='), bridge.indexOf('// [fromCfi] starts reading')), context)
    assert.deepEqual(Array.from(context.speechSentencesFor(doc, 0, null), s => s.text), ['Start.', 'Finish.'])
})
