import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import vm from 'node:vm'
import { test } from 'node:test'
import { JSDOM } from 'jsdom'

const overlay = await readFile(new URL('../src/main/assets/opus-overlay.js', import.meta.url), 'utf8')
const { chapterReviewSilence } = await import('data:text/javascript;base64,' + Buffer.from(overlay).toString('base64'))
const bridge = await readFile(new URL('../src/main/assets/bridge.js', import.meta.url), 'utf8')
const cfiSource = (await readFile(new URL('../src/main/assets/foliate/epubcfi.js', import.meta.url), 'utf8'))
    .replaceAll('export const ', 'const ')
const source = bridge.slice(bridge.indexOf('const speech ='), bridge.indexOf('// [fromCfi] starts reading'))

function setup(html, { fixedLayout = false, index = 0, existingContext = null } = {}) {
    const { window } = new JSDOM(html)
    const context = existingContext ?? vm.createContext({
        chapterReviewSilence, NodeFilter: window.NodeFilter,
        fixedLayout,
        view: { getCFI: () => 'epubcfi(test)' },
        segmenterFor: () => new Intl.Segmenter('en', { granularity: 'sentence' }),
    })
    if (!existingContext) vm.runInContext(source, context)
    const sentences = context.speechSentencesFor(window.document, index, null)
    return { context, sentences, document: window.document }
}

test('common titles stay with the following name without a spoken full stop', () => {
    for (const title of ['Mr', 'Mrs', 'Ms', 'Mx', 'Dr', 'Prof', 'Rev', 'Fr', 'Capt', 'Lt', 'Col', 'Gen', 'Sgt', 'Maj', 'Cmdr', 'Hon', 'Pres', 'Gov', 'Sen', 'Rep', 'Supt', 'Det']) {
        const { sentences } = setup(`<p>${title}. Smith arrived. They left.</p>`)
        assert.deepEqual(Array.from(sentences, s => s.text), [`${title} Smith arrived.`, 'They left.'], title)
    }
})

test('multiple and lowercase titles survive inline formatting and a line break', () => {
    const { sentences } = setup('<p>mr. <em>Smith</em> met Dr.\nJones and Mrs. Brown. Goodbye!</p>')
    assert.deepEqual(Array.from(sentences, s => s.text), ['mr Smith met Dr Jones and Mrs Brown.', 'Goodbye!'])
})

test('consecutive titles stay with the name', () => {
    const { sentences } = setup('<p>Dr. Prof. Smith arrived. They left.</p>')
    assert.deepEqual(Array.from(sentences, s => s.text), ['Dr Prof Smith arrived.', 'They left.'])
})

test('spoken name offsets still highlight the original text after removing title periods', () => {
    const { context, sentences } = setup('<p>  Mr. <em>Smith</em> met Dr.\nJones. </p>')
    const sentence = sentences[0]
    context.sentenceId = sentence.id
    const start = sentence.text.indexOf('Jones')
    const range = vm.runInContext(`speech.sentences.get(sentenceId).rangeForOffsets(${start}, ${start + 5})`, context)
    assert.equal(range.toString(), 'Jones')
    assert.equal(vm.runInContext('speech.sentences.get(sentenceId).range.toString()', context), 'Mr. Smith met Dr.\nJones.')
})

test('ordinary full stops, decimals and words ending in title letters are unchanged', () => {
    const { sentences } = setup('<p>It cost 3.14. The hydr. dried. Done?</p>')
    assert.deepEqual(Array.from(sentences, s => s.text), ['It cost 3.14.', 'The hydr. dried.', 'Done?'])
})

test('a title at a paragraph boundary or end of text keeps its period', () => {
    const { sentences } = setup('<p>They called him Dr.</p><p>Smith arrived.</p><p>Mr.</p>')
    assert.deepEqual(Array.from(sentences, s => s.text), ['They called him Dr.', 'Smith arrived.', 'Mr.'])
})

test('numbered references stay with their numbers', () => {
    for (const abbreviation of ['No', 'Nos', 'Vol', 'Ch', 'Chap', 'Fig', 'Figs', 'Eq', 'Eqs', 'Sec', 'p', 'pp']) {
        const { sentences } = setup(`<p>See ${abbreviation}. 12 for details. Continue.</p>`)
        assert.deepEqual(Array.from(sentences, s => s.text), [`See ${abbreviation} 12 for details.`, 'Continue.'], abbreviation)
    }
})

test('name initials stay together and an initial after a title stays with the surname', () => {
    for (const [source, expected] of [['J. R. R. Tolkien', 'J R R Tolkien'], ['Mr. J. Smith', 'Mr J Smith']]) {
        const { sentences } = setup(`<p>${source} wrote this. Continue.</p>`)
        assert.deepEqual(Array.from(sentences, s => s.text), [`${expected} wrote this.`, 'Continue.'])
    }
})

test('dotted acronyms and clock abbreviations preserve sentence endings', () => {
    const { sentences } = setup('<p>The U.S. government meets at 9 a.m. today. Return at 5 p.m. Tomorrow is fine.</p>')
    assert.deepEqual(Array.from(sentences, s => s.text), [
        'The U S government meets at 9 a m today.', 'Return at 5 p m.', 'Tomorrow is fine.',
    ])
})

test('familiar prose abbreviations are spoken as words', () => {
    const { sentences } = setup('<p>Try e.g. London, i.e. the capital. Tea vs. coffee, etc., are choices. Bring cups etc. Then leave.</p>')
    assert.deepEqual(Array.from(sentences, s => s.text), [
        'Try for example London, that is the capital.',
        'Tea versus coffee, et cetera, are choices.', 'Bring cups et cetera.', 'Then leave.',
    ])
})

test('versus and examples can precede proper names', () => {
    const { sentences } = setup('<p>India vs. Australia is next. Try e.g. Paris.</p>')
    assert.deepEqual(Array.from(sentences, s => s.text), ['India versus Australia is next.', 'Try for example Paris.'])
})

test('paragraphs, headings and scene breaks have pauses but ordinary sentences do not', () => {
    const { sentences } = setup('<p>One. Two.</p><p>Three.</p><h2>Chapter Two</h2><p>Four.</p><hr><p>Five.</p>')
    assert.deepEqual(Array.from(sentences, s => s.pauseBeforeMs), [0, 0, 250, 600, 600, 900])
    assert.deepEqual(Array.from(sentences, s => s.paragraphBefore), [false, false, true, true, true, true])
})

test('sentence start locators point to the beginning of each source range', () => {
    const { context } = setup('<p>First. Second.</p>')
    context.view.getCFI = (_, range) => `${range.startOffset}:${range.endOffset}`
    const document = new JSDOM('<p>First. Second.</p>').window.document
    const sentences = context.speechSentencesFor(document, 0, null)
    assert.deepEqual(Array.from(sentences, s => s.startCfi), ['0:0', '7:7'])
    assert.deepEqual(Array.from(sentences, s => s.resumeCfi), ['6:6', '14:14'])
})

test('sentences carry their table-of-contents chapter or a section fallback', () => {
    const { context } = setup('<p>First. Second.</p>')
    context.view.getProgressOf = (_, range) => ({ tocItem: { id: range.startOffset < 7 ? 3 : 4 } })
    const document = new JSDOM('<p>First. Second.</p>').window.document
    const sentences = context.speechSentencesFor(document, 0, null)
    assert.deepEqual(Array.from(sentences, s => s.chapterKey), ['toc:3', 'toc:4'])
    context.view.getProgressOf = () => ({ tocItem: null })
    assert.deepEqual(Array.from(context.speechSentencesFor(document, 7, null), s => s.chapterKey),
        ['section:7', 'section:7'])
})

test('real contents progress carries chapter identity across sections and changes at a heading', async () => {
    const progressSource = (await readFile(new URL('../src/main/assets/foliate/progress.js', import.meta.url), 'utf8'))
        .replaceAll('export class ', 'class ')
    const progressContext = vm.createContext({})
    vm.runInContext(`${progressSource}\nglobalThis.TOCProgress = TOCProgress`, progressContext)
    const progress = new progressContext.TOCProgress()
    await progress.init({
        toc: [{ href: 'one#first' }, { href: 'three#second' }],
        ids: ['one', 'two', 'three'],
        splitHref: href => href.split('#'),
        getFragment: (doc, fragment) => doc.getElementById(fragment),
    })
    const { context } = setup('<p>Initial.</p>')
    context.view.getProgressOf = (index, range) => ({ tocItem: progress.getProgress(index, range) })
    const one = new JSDOM('<h2 id="first">First.</h2>').window.document
    const two = new JSDOM('<p>Continues.</p>').window.document
    const three = new JSDOM('<p>End of first.</p><h2 id="second">Second.</h2>').window.document
    const keys = [one, two, three].map((doc, index) =>
        Array.from(context.speechSentencesFor(doc, index, null), s => s.chapterKey))
    assert.deepEqual(keys, [['toc:0'], ['toc:0'], ['toc:0', 'toc:1']])
})

test('inline whitespace between styled words is preserved', () => {
    const { sentences } = setup('<p><em>Hello</em> <strong>world.</strong></p>')
    assert.equal(sentences[0].text, 'Hello world.')
})

test('wrapped EPUB lines stay in one sentence and map back to the original text', () => {
    const { context, sentences } = setup('<p>She walked\ninto <em>the</em>\r\nroom<br>without stopping.</p><p>Then she left.</p>')
    assert.deepEqual(Array.from(sentences, s => s.text), ['She walked into the room without stopping.', 'Then she left.'])
    assert.deepEqual(Array.from(sentences, s => s.pauseBeforeMs), [0, 250])
    context.sentenceId = sentences[0].id
    const start = sentences[0].text.indexOf('room')
    assert.equal(vm.runInContext(`speech.sentences.get(sentenceId).rangeForOffsets(${start}, ${start + 4}).toString()`, context), 'room')
})

test('Crime and Punishment Chapter I opening has no stops at printed wraps or abbreviated places', () => {
    const { context, sentences } = setup(`<p>
      On an exceptionally hot evening early in July a young man came out of the
      garret in which he lodged in S. Place and walked slowly, as though in
      hesitation, towards K. bridge.
    </p>`)
    assert.deepEqual(Array.from(sentences, s => s.text), [
        'On an exceptionally hot evening early in July a young man came out of the garret in which he lodged in S Place and walked slowly, as though in hesitation, towards K bridge.',
    ])
    context.sentenceId = sentences[0].id
    for (const word of ['garret', 'Place', 'hesitation', 'bridge']) {
        const start = sentences[0].text.indexOf(word)
        assert.equal(vm.runInContext(`speech.sentences.get(sentenceId).rangeForOffsets(${start}, ${start + word.length}).toString()`, context), word)
    }
})

test('soft line separators and blank lines do not create paragraph boundaries inside a paragraph', () => {
    const { sentences } = setup('<p>She walked\u2028into the room.\n  \nHe stayed.<br><br>She returned.</p><p>Next paragraph.</p>')
    assert.deepEqual(Array.from(sentences, s => s.text), ['She walked into the room.', 'He stayed.', 'She returned.', 'Next paragraph.'])
    assert.deepEqual(Array.from(sentences, s => s.paragraphBefore), [false, false, false, true])
})

test('blank source lines and single or repeated BR elements do not create paragraph boundaries', () => {
    const { sentences } = setup('<p>First sentence.\n\nSecond sentence.<br>Third sentence.<br><br>Fourth sentence.</p>')
    assert.deepEqual(Array.from(sentences, sentence => sentence.paragraphBefore), [false, false, false, false])
})

test('empty spacers preserve explicit prose paragraphs without adding extra boundaries', () => {
    const { sentences } = setup(
        '<div class="prose"><div>First paragraph without punctuation</div>' +
        '<div class="spacer" style="height: 2em"></div>' +
        '<div>Second paragraph without punctuation</div><div>Third paragraph.</div></div>',
    )
    assert.deepEqual(Array.from(sentences, sentence => sentence.paragraphBefore), [false, true, true])
})

test('adjacent punctuation-free p elements remain separate logical paragraphs', () => {
    const { sentences } = setup('<p>First unfinished paragraph</p><p>Second unfinished paragraph</p>')
    assert.deepEqual(Array.from(sentences, sentence => sentence.paragraphBefore), [false, true])
})

test('leaf div prose is distinguished from generic layout wrappers and source-code blocks', () => {
    const prose = setup(
        '<div class="prose"><div>First paragraph without punctuation</div>' +
        '<div>Second paragraph without punctuation</div></div>',
    )
    assert.deepEqual(Array.from(prose.sentences, sentence => sentence.paragraphBefore), [false, true])

    const layout = setup(
        '<section><div class="layout"><span>First sentence.</span></div></section>' +
        '<section><div class="layout"><span>Second sentence.</span></div></section>' +
        '<div class="code"><pre>line one\nline two\nline three</pre></div>',
    )
    assert.deepEqual(Array.from(layout.sentences, sentence => sentence.paragraphBefore), [false, false, false])
    assert.deepEqual(Array.from(layout.sentences, sentence => sentence.pauseBeforeMs), [0, 250, 250])

    const marked = setup('<div role="paragraph">First.</div><div epub:type="paragraph">Second.</div>')
    assert.deepEqual(Array.from(marked.sentences, sentence => sentence.paragraphBefore), [false, true])
})

test('headings, list items and explicit scene breaks remain logical paragraph boundaries', () => {
    const { sentences } = setup(
        '<h2>Chapter heading</h2><p>Opening paragraph.</p>' +
        '<ul><li>First list item without punctuation</li><li>Second list item without punctuation</li></ul>' +
        '<hr><p>After the scene break.</p>',
    )
    assert.deepEqual(Array.from(sentences, sentence => sentence.paragraphBefore), [false, true, true, true, true])
})

test('headings end before opening prose in a layout wrapper', () => {
    const { sentences } = setup('<h2>Chapter One</h2><section><div>Opening sentence.</div></section>')
    assert.deepEqual(Array.from(sentences, s => s.paragraphBefore), [false, true])
    assert.deepEqual(Array.from(sentences, s => s.pauseBeforeMs), [0, 600])
})

test('entering and leaving a paragraph counts, but changing layout wrappers alone does not', () => {
    const { sentences } = setup(
        '<p>First.</p><section>Second.</section><section>Still second.</section><p>Third.</p>',
    )
    assert.deepEqual(Array.from(sentences, s => s.paragraphBefore), [false, true, false, true])
    assert.deepEqual(Array.from(sentences, s => s.pauseBeforeMs), [0, 250, 250, 250])
})

test('unwrapped prose stays separate from adjacent paragraphs without punctuation', () => {
    const { sentences } = setup('Opening words<p>Middle paragraph</p>Closing words')
    assert.deepEqual(Array.from(sentences, s => s.text), ['Opening words', 'Middle paragraph', 'Closing words'])
    assert.deepEqual(Array.from(sentences, s => s.paragraphBefore), [false, true, true])
})

test('OCR paragraph markers split punctuation-free paragraphs but ordinary wrapped lines stay together', () => {
    const { sentences } = setup(
        '<div class="textLayer"><span>Unfinished paragraph</span><span> continues on the next line</span><span data-paragraph-before>Another paragraph without a stop</span></div>',
        { fixedLayout: true },
    )
    assert.deepEqual(Array.from(sentences, sentence => sentence.text), [
        'Unfinished paragraph continues on the next line',
        'Another paragraph without a stop',
    ])
    assert.deepEqual(Array.from(sentences, sentence => sentence.paragraphBefore), [false, true])
})

test('OCR page-top paragraph marker survives as metadata without adding a startup pause', () => {
    const marked = setup('<div class="textLayer"><span data-paragraph-before>New paragraph</span></div>', { fixedLayout: true })
    const continued = setup('<div class="textLayer"><span>Continued paragraph</span></div>', { fixedLayout: true })
    assert.equal(marked.sentences[0].paragraphBefore, true)
    assert.equal(marked.sentences[0].pauseBeforeMs, 0)
    assert.equal(continued.sentences[0].paragraphBefore, false)
})

test('marked footnote references are skipped but mathematical superscripts remain', () => {
    const { sentences } = setup('<p>Hello<sup><a href="#n">1</a></sup> world. Read x<sup>2</sup>.</p><p>Yes<a role="doc-noteref" href="#n">2</a>.</p>')
    assert.deepEqual(Array.from(sentences, s => s.text), ['Hello world.', 'Read x squared.', 'Yes.'])
})

test('HTML and Unicode numeric exponents preserve their mathematical meaning', () => {
    const { sentences } = setup('<p>Read x<sup>2</sup>, y<sup>3</sup>, z<sup>4</sup> and a<sup>12</sup>.</p><p>Read x², y³, z⁴ and a⁻².</p>')
    assert.deepEqual(Array.from(sentences, s => s.text), [
        'Read x squared, y cubed, z to the power of four and a to the power of 12.',
        'Read x squared, y cubed, z to the power of four and a to the power of minus two.',
    ])
})

test('expanded exponents and following words highlight their original source without changing the book', () => {
    for (const exponent of ['<sup><em>2</em></sup>', '²', '<sup>12</sup>', '⁻²']) {
        const before = `<p>Read x${exponent} then continue.</p>`
        const { context, sentences, document } = setup(before)
        const sentence = sentences[0]
        context.sentenceId = sentence.id
        const start = sentence.text.indexOf(exponent.includes('12') || exponent === '⁻²' ? 'to the power' : 'squared')
        const end = sentence.text.indexOf(' then')
        assert.equal(vm.runInContext(`speech.sentences.get(sentenceId).rangeForOffsets(${start}, ${end}).toString()`, context),
            exponent === '²' ? '²' : exponent === '⁻²' ? '⁻²' : exponent.includes('12') ? '12' : '2')
        const word = sentence.text.indexOf('continue')
        assert.equal(vm.runInContext(`speech.sentences.get(sentenceId).rangeForOffsets(${word}, ${word + 8}).toString()`, context), 'continue')
        assert.equal(document.body.innerHTML, before)
    }
})

test('ordinary digits and standalone superscripts are preserved while symbolic powers are spoken', () => {
    const { sentences } = setup('<p>Read x2, x<sup>n</sup> and H<sub>2</sub>O.</p><p><sup>2</sup> is a label.</p>')
    assert.deepEqual(Array.from(sentences, s => s.text), ['Read x2, x to the power of n and H2O.', '2 is a label.'])
})

test('adjacent factors, symbolic powers and fractional powers retain their boundaries', () => {
    const { sentences } = setup('<p>Read x²y, x<sup>n</sup>, xⁿ and x<sup>1/2</sup>.</p>')
    assert.equal(sentences[0].text, 'Read x squared y, x to the power of n, x to the power of n and x to the power of one over two.')
})

test('MathML fractions and powers retain their structure instead of concatenating digits', () => {
    const { context, sentences } = setup('<p>Read <math><mfrac><mn>1</mn><mn>2</mn></mfrac></math> then <math><msup><mi>x</mi><mi>n</mi></msup></math> next.</p>')
    assert.equal(sentences[0].text, 'Read one over two then x to the power of n next.')
    context.sentenceId = sentences[0].id
    const start = sentences[0].text.indexOf('one')
    assert.equal(vm.runInContext(`speech.sentences.get(sentenceId).rangeForOffsets(${start}, ${start + 12}).toString()`, context), '12')
    const next = sentences[0].text.indexOf('next')
    assert.equal(vm.runInContext(`speech.sentences.get(sentenceId).rangeForOffsets(${next}, ${next + 4}).toString()`, context), 'next')
})

test('fractional MathML exponents and nested fractions preserve numerator and denominator boundaries', () => {
    const { sentences } = setup('<p>Read <math><msup><mi>x</mi><mrow><mfrac><mn>1</mn><mn>2</mn></mfrac></mrow></msup></math>.</p><p>Read <math><mfrac><mfrac><mn>1</mn><mn>2</mn></mfrac><mn>3</mn></mfrac></math>.</p>')
    assert.deepEqual(Array.from(sentences, s => s.text), ['Read x to the power of one over two.', 'Read fraction one over two end fraction over three.'])
})

test('squared units and trigonometric functions are mathematical bases, not prose footnotes', () => {
    const { sentences } = setup('<p>Read 5 cm² and sin<sup>2</sup>x.</p>')
    assert.equal(sentences[0].text, 'Read 5 cm squared and sin squared x.')
})

test('mixed Unicode, HTML and MathML powers keep their order and later highlight offsets', () => {
    const { context, sentences } = setup('<p>Read x². Then y<sup>3</sup>. Finally <math><msup><mi>z</mi><mn>4</mn></msup></math> ends.</p>')
    assert.deepEqual(Array.from(sentences, s => s.text), ['Read x squared.', 'Then y cubed.', 'Finally z to the power of four ends.'])
    context.sentenceId = sentences[2].id
    const start = sentences[2].text.indexOf('four')
    assert.equal(vm.runInContext(`speech.sentences.get(sentenceId).rangeForOffsets(${start}, ${start + 4}).toString()`, context), '4')
    const ends = sentences[2].text.indexOf('ends')
    assert.equal(vm.runInContext(`speech.sentences.get(sentenceId).rangeForOffsets(${ends}, ${ends + 4}).toString()`, context), 'ends')
})

test('linked powers survive while semantic and prose footnotes remain silent', () => {
    const { sentences } = setup('<p>Read x<sup><a href="#equation">2</a></sup>. Sentence<sup>2</sup> continues. Sentence² continues. Read x<sup><a role="doc-noteref" href="#note">3</a></sup>.</p>')
    assert.deepEqual(Array.from(sentences, s => s.text), ['Read x squared.', 'Sentence continues.', 'Sentence continues.', 'Read x.'])
})

test('links to marked footnote targets override apparent mathematical bases', () => {
    const { sentences } = setup('<p>Read x<sup><a href="#note">2</a></sup>.</p><aside id="note" role="doc-footnote" hidden>Footnote</aside>')
    assert.equal(sentences[0].text, 'Read x.')
})

test('explicitly raised PDF digits become powers without rewriting ordinary digits', () => {
    const { context, sentences } = setup('<div class="textLayer"><span>Read x</span><span style="vertical-align:super">2</span><span> then x2.</span></div>', { fixedLayout: true })
    assert.equal(sentences[0].text, 'Read x squared then x2.')
    context.sentenceId = sentences[0].id
    const start = sentences[0].text.indexOf('squared')
    assert.equal(vm.runInContext(`speech.sentences.get(sentenceId).rangeForOffsets(${start}, ${start + 7}).toString()`, context), '2')
})

test('PDF powers require a smaller raised adjacent span, not merely a higher position', () => {
    const { window } = new JSDOM('<div class="textLayer"><span>Read x</span><span>2</span><span> then y</span><span>3</span><span> ends.</span></div>')
    const spans = window.document.querySelectorAll('span')
    const boxes = [[0, 20, 60, 40], [60, 15, 68, 29], [68, 20, 128, 40], [128, 20, 138, 40], [138, 20, 200, 40]]
    spans.forEach((span, i) => {
        const [left, top, right, bottom] = boxes[i]
        span.getBoundingClientRect = () => ({ left, top, right, bottom, width: right - left, height: bottom - top })
        span.style.fontSize = i === 1 ? '14px' : '20px'
    })
    const context = vm.createContext({ NodeFilter: window.NodeFilter, fixedLayout: true, view: { getCFI: () => 'epubcfi(test)' }, segmenterFor: () => new Intl.Segmenter('en', { granularity: 'sentence' }) })
    vm.runInContext(source, context)
    assert.equal(context.speechSentencesFor(window.document, 0, null)[0].text, 'Read x squared then y3 ends.')
})

test('PDF wraps join words, retain compound hyphens and map the original printed text', () => {
    const { context, sentences } = setup('<div class="textLayer"><span>An inter-</span><br><span>national well-</span><br><span>known soft\u00adhyphen.</span></div>', { fixedLayout: true })
    assert.equal(sentences[0].text, 'An international well-known softhyphen.')
    context.sentenceId = sentences[0].id
    const start = sentences[0].text.indexOf('international')
    assert.equal(vm.runInContext(`speech.sentences.get(sentenceId).rangeForOffsets(${start}, ${start + 13}).toString()`, context), 'inter-national')
})

test('PDF margin headers require three distinct pages and body text is never removed', () => {
    const html = '<div class="textLayer"><span style="top:2%">Running Header.</span><br><span style="top:40%">Running Header.</span><br><span style="top:97%">12</span></div>'
    const first = setup(html, { fixedLayout: true, index: 0 })
    const read = index => setup(html, { fixedLayout: true, index, existingContext: first.context }).sentences
    assert.equal(first.sentences.length, 2)
    assert.equal(read(0).length, 2)
    assert.equal(read(1).length, 2)
    assert.equal(read(2).length, 1)
    assert.equal(read(3)[0].text, 'Running Header.')
})

test('expanded speech maps both abbreviations and subsequent words to the original text', () => {
    const { context, sentences } = setup('<p>Try e.g. <em>London</em> today.</p>')
    const sentence = sentences[0]
    context.sentenceId = sentence.id
    for (const [spoken, original] of [['for example', 'e.g.'], ['London', 'London'], ['today', 'today']]) {
        const start = sentence.text.indexOf(spoken)
        assert.ok(start >= 0)
        const range = vm.runInContext(`speech.sentences.get(sentenceId).rangeForOffsets(${start}, ${start + spoken.length})`, context)
        assert.equal(range.toString(), original)
    }
})

test('list labels, paragraph boundaries, ambiguous abbreviations and decimals keep their stops', () => {
    const { sentences } = setup('<p>A. First item.</p><p>See Fig.</p><p>12 is next. Acme Inc. They left. It cost 3.14.</p>')
    assert.deepEqual(Array.from(sentences, s => s.text), [
        'A.', 'First item.', 'See Fig.', '12 is next.', 'Acme Inc.', 'They left.', 'It cost 3.14.',
    ])
})

test('French honorific stays with its name and retains its period for native pronunciation', () => {
    const { sentences } = setup('<p>M. Dupont met M. Émile. They left.</p>')
    assert.deepEqual(Array.from(sentences, s => s.text), ['M. Dupont met M. Émile.', 'They left.'])
})

test('chapter progress includes the text before a mid-chapter speech start', () => {
    const { context, document } = setup('<p>First sentence. Second sentence. Final sentence.</p>')
    const from = document.createRange()
    const text = document.querySelector('p').firstChild
    from.setStart(text, text.textContent.indexOf('Second'))
    from.collapse(true)
    const sentences = context.speechSentencesFor(document, 0, from)
    assert.equal(sentences[0].text, 'Second sentence.')
    assert.equal(sentences[0].progressOrder, 1)
    assert.ok(vm.runInContext('speech.chapterStartProgress', context) > 0.3)
    context.speechSentencesFor(document, 0, null)
    assert.equal(vm.runInContext('speech.chapterStartProgress', context), 0)
})

function resumeHarness({ fixedLayout = false, initial = 0 } = {}) {
    const docs = [
        new JSDOM(fixedLayout
            ? '<div class="textLayer"><p>Page one. Another sentence.</p></div>'
            : '<p>First sentence.  Second sentence. Third sentence.</p>').window.document,
        new JSDOM(fixedLayout
            ? '<div class="textLayer"><p>Page two. Last sentence.</p></div>'
            : '<p>Next chapter. More text.</p>').window.document,
    ]
    let active = initial
    const calls = []
    const replies = []
    const reader = {
        book: { sections: [{}, {}] },
        lastLocation: null,
        renderer: { getContents: () => [{ index: active, doc: docs[active] }] },
        getCFI: (index, range) => `cfi:${index}:${range.startOffset}`,
        resolveCFI: cfi => {
            const match = /^cfi:(\d+):(\d+)$/.exec(cfi)
            if (!match) throw new Error('invalid')
            const index = Number(match[1])
            return { index, anchor: doc => {
                const text = doc.querySelector('p').firstChild
                const range = doc.createRange()
                range.setStart(text, Number(match[2]))
                range.collapse(true)
                return range
            } }
        },
        goTo: async target => {
            calls.push(target)
            active = typeof target === 'number' ? target : Number(target.split(':')[1])
            const range = docs[active].createRange()
            range.selectNodeContents(docs[active].querySelector('p'))
            reader.lastLocation = { range }
            return { index: active }
        },
    }
    const context = vm.createContext({
        chapterReviewSilence, NodeFilter: docs[0].defaultView.NodeFilter,
        fixedLayout,
        speechNavigationDepth: 0,
        view: reader,
        currentContent: () => reader.renderer.getContents()[0],
        whenFixedPageRendered: async () => {},
        post: (type, payload) => replies.push({ type, payload }),
        segmenterFor: () => new Intl.Segmenter('en', { granularity: 'sentence' }),
    })
    const start = bridge.indexOf('const speech =')
    const end = bridge.indexOf('function nextSpeechChunk(requestId')
    vm.runInContext(bridge.slice(start, end), context)
    return { context, docs, calls, replies, reader }
}

function speechNavigationHarness() {
    const h = resumeHarness()
    h.context.clearSpeechMark = () => {}
    const start = bridge.indexOf('// [fromCfi] starts reading')
    const end = bridge.indexOf('\nasync function markSpeech', start)
    vm.runInContext(bridge.slice(start, end), h.context)
    return h
}

test('unread section inspection respects spine order without moving the page or disrupting playback', async () => {
    const h = speechNavigationHarness()
    h.reader.book.sections = [
        { createDocument: async () => h.docs[0] },
        { linear: 'no' },
        { createDocument: async () => h.docs[1] },
    ]
    vm.runInContext("speech.index = 2; speech.sentences.set('current', { marker: 9 })", h.context)
    await h.context.inspectSpeechSection(1, 'cfi:2:0', null)
    await h.context.inspectSpeechSection(2, 'cfi:2:0', 2)
    await h.context.inspectSpeechSection(3, 'cfi:2:0', 0)
    const [current, earlier, beginning] = h.replies.map(r => r.payload)
    assert.equal(current.sectionIndex, 2)
    assert.equal(earlier.sectionIndex, 0)
    assert.equal(earlier.sentences.at(-1).text, 'Third sentence.')
    assert.equal(earlier.sentences[0].paragraphBefore, true)
    assert.equal(beginning.sectionIndex, undefined)
    assert.deepEqual(h.calls, [])
    assert.equal(vm.runInContext('speech.index', h.context), 2)
    assert.equal(vm.runInContext("speech.sentences.get('current').marker", h.context), 9)
})

test('a failed section navigation is distinct from end-of-book and preserves speech position', async () => {
    const h = speechNavigationHarness()
    vm.runInContext('speech.index = 0', h.context)
    h.reader.goTo = async () => undefined

    await h.context.nextSpeechChunk(9)

    const reply = h.replies.find(event => event.type === 'reply').payload
    assert.equal(reply.endOfBook, false)
    assert.equal(reply.navigationFailed, true)
    assert.equal(reply.sentences.length, 0)
    assert.equal(vm.runInContext('speech.index', h.context), 0)
})

test('only exhausting the section list reports end-of-book', async () => {
    const h = speechNavigationHarness()
    vm.runInContext('speech.index = 1', h.context)

    await h.context.nextSpeechChunk(10)

    const reply = h.replies.find(event => event.type === 'reply').payload
    assert.equal(reply.endOfBook, true)
    assert.equal(reply.navigationFailed, undefined)
    assert.deepEqual(h.calls, [])
})

test('a late timed-out navigation is rejected before retrying the same intended section', async () => {
    const h = speechNavigationHarness()
    vm.runInContext('speech.index = 0', h.context)
    const originalGoTo = h.reader.goTo
    const requested = []
    const pending = []
    h.reader.goTo = target => {
        requested.push(target)
        return new Promise(resolve => pending.push(async () => resolve(await originalGoTo(target))))
    }

    const expired = h.context.nextSpeechChunk(101, 0)
    await Promise.resolve()
    assert.deepEqual(requested, [1])
    const retry = h.context.nextSpeechChunk(102, 0)
    h.context.cancelSpeechNavigation(101)
    assert.deepEqual(requested, [1])

    await pending[0]()
    await expired
    await Promise.resolve()
    await Promise.resolve()
    assert.deepEqual(requested, [1, 1])
    await pending[1]()
    await retry

    const stale = h.replies.find(event => event.type === 'reply' && event.payload.requestId === 101).payload
    const accepted = h.replies.find(event => event.type === 'reply' && event.payload.requestId === 102).payload
    assert.equal(stale.stale, true)
    assert.equal(stale.endOfBook, false)
    assert.equal(accepted.sectionIndex, 1)
    assert.equal(accepted.sentences[0].text, 'Next chapter.')
    assert.equal(vm.runInContext('speech.index', h.context), 1)
})

test('a late next-section result cannot overwrite an explicit segment replay', async () => {
    const h = speechNavigationHarness()
    vm.runInContext('speech.index = 0', h.context)
    const originalGoTo = h.reader.goTo
    const requested = []
    const pending = []
    h.reader.goTo = target => {
        requested.push(target)
        return new Promise(resolve => pending.push(async () => resolve(await originalGoTo(target))))
    }

    const expired = h.context.nextSpeechChunk(201, 0)
    await Promise.resolve()
    const replay = h.context.startSpeech(202, 'cfi:0:0')
    h.context.cancelSpeechNavigation(201)
    assert.deepEqual(requested, [1])

    await pending[0]()
    await expired
    await new Promise(resolve => setImmediate(resolve))
    assert.deepEqual(requested, [1, 0])
    await pending[1]()
    await new Promise(resolve => setImmediate(resolve))
    assert.deepEqual(requested, [1, 0, 'cfi:0:0'])
    await pending[2]()
    await replay

    const stale = h.replies.find(event => event.type === 'reply' && event.payload.requestId === 201).payload
    const accepted = h.replies.find(event => event.type === 'reply' && event.payload.requestId === 202).payload
    assert.equal(stale.stale, true)
    assert.equal(accepted.sectionIndex, 0)
    assert.equal(accepted.sentences[0].text, 'First sentence.')
    assert.equal(vm.runInContext('speech.index', h.context), 0)
})

for (const fixedLayout of [false, true]) {
    test(`${fixedLayout ? 'PDF page' : 'EPUB chapter'} locators resolve in their requested section`, async () => {
        const h = resumeHarness({ fixedLayout })
        const text = h.docs[1].querySelector('p').firstChild.data
        const offset = text.indexOf(fixedLayout ? 'Last' : 'More')
        await h.context.startSpeech(42, `cfi:1:${offset}`)
        const reply = h.replies.find(event => event.type === 'reply').payload
        assert.equal(reply.resumeFailed, undefined)
        assert.equal(reply.sentences[0].text, fixedLayout ? 'Last sentence.' : 'More text.')
        assert.equal(reply.sentences[0].progressOrder, 1000001)
        assert.deepEqual(h.calls, [1, `cfi:1:${offset}`])
    })
}

test('native-text PDF pages retain their existing speech path when OCR speech data is unavailable', async () => {
    const h = resumeHarness({ fixedLayout: true })
    h.reader.book.getRecognizedSpeechPage = async () => null
    h.context.clearSpeechMark = () => {}
    const start = bridge.indexOf('function nextSpeechChunk(requestId')
    const end = bridge.indexOf('\nasync function markSpeech', start)
    vm.runInContext(bridge.slice(start, end), h.context)
    await h.context.startSpeech(1, null)
    const first = h.replies.find(event => event.type === 'reply').payload
    assert.deepEqual(Array.from(first.sentences, sentence => sentence.text), ['Page one.', 'Another sentence.'])
    await h.context.nextSpeechChunk(2, first.sectionIndex)
    const next = h.replies.find(event => event.type === 'reply' && event.payload.requestId === 2).payload
    assert.deepEqual(Array.from(next.sentences, sentence => sentence.text), ['Page two.', 'Last sentence.'])
})

test('same-section locator navigates to the matching sentence instead of the visible page', async () => {
    const h = resumeHarness()
    const offset = h.docs[0].querySelector('p').firstChild.data.indexOf('Third')
    await h.context.startSpeech(1, `cfi:0:${offset}`)
    const reply = h.replies.find(event => event.type === 'reply').payload
    assert.equal(reply.sentences[0].text, 'Third sentence.')
    assert.equal(reply.sentences[0].progressOrder, 2)
    assert.deepEqual(h.calls, [`cfi:0:${offset}`])
})

test('opening, narration navigation and delayed layout anchors do not replace visual progress', () => {
    const start = bridge.indexOf('function preserveVisualPosition(')
    const end = bridge.indexOf('\n}', start) + 2
    const context = vm.createContext({ hasOpened: false, speechNavigationDepth: 0 })
    vm.runInContext(bridge.slice(start, end), context)
    assert.equal(context.preserveVisualPosition('navigation'), true)
    context.hasOpened = true
    assert.equal(context.preserveVisualPosition('anchor'), true)
    assert.equal(context.preserveVisualPosition('page'), false)
    context.speechNavigationDepth = 1
    assert.equal(context.preserveVisualPosition('page'), true)
})

test('a saved sentence-end CFI round-trips through Foliate and resumes that sentence', async () => {
    const h = resumeHarness()
    const cfi = vm.runInContext(`(() => { ${cfiSource}
        return { fake, joinIndir, fromRange, parse, toRange }
    })()`, h.context)
    h.reader.getCFI = (index, range) => cfi.joinIndir(cfi.fake.fromIndex(index), cfi.fromRange(range))
    h.reader.resolveCFI = value => {
        const parts = cfi.parse(value)
        const index = cfi.fake.toIndex((parts.parent ?? parts).shift())
        return { index, anchor: doc => cfi.toRange(doc, parts) }
    }
    h.reader.goTo = async target => {
        h.calls.push(target)
        const range = h.docs[0].createRange()
        range.selectNodeContents(h.docs[0].querySelector('p'))
        h.reader.lastLocation = { range }
        return typeof target === 'number' ? { index: target } : h.reader.resolveCFI(target)
    }
    const text = h.docs[0].querySelector('p').firstChild
    const end = h.docs[0].createRange()
    end.setStart(text, text.data.indexOf('Third') - 1)
    end.collapse(true)
    const saved = h.reader.getCFI(0, end)
    await h.context.startSpeech(1, saved)
    const reply = h.replies.find(event => event.type === 'reply').payload
    assert.equal(reply.resumeFailed, undefined)
    assert.equal(reply.sentences[0].text, 'Second sentence.')
    const nextStart = reply.sentences[1].startCfi
    h.replies.length = 0
    await h.context.startSpeech(2, nextStart)
    const restarted = h.replies.find(event => event.type === 'reply').payload
    assert.equal(restarted.resumeFailed, undefined)
    assert.equal(restarted.sentences[0].text, 'Third sentence.')
})

test('invalid furthest locator is reported separately without producing speech', async () => {
    const h = resumeHarness()
    await h.context.startSpeech(1, null, 'invalid')
    const reply = h.replies.find(event => event.type === 'reply').payload
    assert.equal(reply.resumeFailed, true)
    assert.equal(reply.invalidFurthest, true)
    assert.equal(reply.sentences.length, 0)
})

test('failed cross-section locator validation restores the displayed page', async () => {
    for (const furthest of [false, true]) {
        const h = resumeHarness()
        h.reader.lastLocation = { cfi: 'cfi:0:0' }
        await h.context.startSpeech(1, furthest ? null : 'cfi:1:999', furthest ? 'cfi:1:999' : null)
        const reply = h.replies.find(event => event.type === 'reply').payload
        assert.equal(reply.resumeFailed, true)
        assert.equal(reply.invalidFurthest, furthest)
        assert.equal(reply.sentences.length, 0)
        assert.deepEqual(h.calls, [1, 'cfi:0:0'])
        assert.equal(h.reader.renderer.getContents()[0].index, 0)
    }
})

test('real CFIs prevent earlier sentences from advancing a legacy furthest checkpoint', async () => {
    for (const [currentSection, furthestSection, expected] of [
        [0, 0, [false, true, true]],
        [0, 1, [false, false, false]],
        [1, 0, [true, true]],
    ]) {
        const h = resumeHarness({ initial: currentSection })
        const cfi = vm.runInContext(`(() => { ${cfiSource}
            return { fake, joinIndir, fromRange, parse, toRange, compare }
        })()`, h.context)
        h.context.EpubCFI = cfi
        h.reader.getCFI = (index, range) => cfi.joinIndir(cfi.fake.fromIndex(index), cfi.fromRange(range))
        h.reader.resolveCFI = value => {
            const parts = cfi.parse(value)
            const index = cfi.fake.toIndex((parts.parent ?? parts).shift())
            return { index, anchor: doc => cfi.toRange(doc, parts) }
        }
        const goTo = h.reader.goTo
        h.reader.goTo = target => goTo(typeof target === 'number' ? target : h.reader.resolveCFI(target).index)
        const initialRange = h.docs[currentSection].createRange()
        initialRange.setStart(h.docs[currentSection].querySelector('p').firstChild, 0)
        initialRange.collapse(true)
        h.reader.lastLocation = { cfi: h.reader.getCFI(currentSection, initialRange) }
        const text = h.docs[furthestSection].querySelector('p').firstChild
        const range = h.docs[furthestSection].createRange()
        range.setStart(text, text.data.indexOf(furthestSection ? 'More' : 'Third') - 1)
        range.collapse(true)
        await h.context.startSpeech(1, null, h.reader.getCFI(furthestSection, range))
        const reply = h.replies.find(event => event.type === 'reply').payload
        assert.deepEqual(Array.from(reply.sentences, s => s.mayAdvanceFurthest), expected)
    }
})

test('a same-section navigation that leaves the saved locator off screen fails safely', async () => {
    const h = resumeHarness()
    const text = h.docs[0].querySelector('p').firstChild
    const visible = h.docs[0].createRange()
    visible.setStart(text, 0)
    visible.setEnd(text, text.data.indexOf('Second'))
    h.reader.lastLocation = { range: visible }
    h.reader.goTo = async () => ({ index: 0 })
    await h.context.startSpeech(1, `cfi:0:${text.data.indexOf('Third')}`)
    const reply = h.replies.find(event => event.type === 'reply').payload
    assert.equal(reply.resumeFailed, true)
    assert.equal(reply.sentences.length, 0)
})

test('invalid and non-sentence locators fail without returning fallback speech', async () => {
    for (const locator of ['invalid', 'cfi:9:0', 'cfi:0:999', 'cfi:0:16']) {
        const h = resumeHarness()
        await h.context.startSpeech(1, locator)
        const reply = h.replies.find(event => event.type === 'reply').payload
        assert.equal(reply.resumeFailed, true, locator)
        assert.equal(reply.sentences.length, 0, locator)
    }
})

function recognizedHarness(pages) {
    const makeItems = lines => lines.map(line => ({
        str: line.text, hasEOL: true, paragraphBefore: !!line.paragraph,
        narrationMargin: !!line.margin,
    }))
    const contents = pages.map(makeItems)
    const docs = contents.map(items => {
        const doc = new JSDOM('<!doctype html><html><head></head><body><div id="canvas"></div><div class="vayana-marks"></div><div class="textLayer"></div><div class="annotationLayer"></div></body></html>').window.document
        const layer = doc.querySelector('.textLayer')
        for (const item of items) {
            const span = doc.createElement('span')
            span.textContent = item.str
            if (item.paragraphBefore) span.dataset.paragraphBefore = ''
            if (item.narrationMargin) span.dataset.narrationMargin = ''
            layer.append(span)
            if (item.hasEOL) {
                const br = doc.createElement('br')
                if (item.narrationMargin) br.dataset.narrationMargin = ''
                layer.append(br)
            }
        }
        const end = doc.createElement('div')
        end.className = 'endOfContent'
        layer.append(end)
        return doc
    })
    let active = 0
    const replies = []
    const marks = []
    const reader = {
        book: {
            sections: pages.map(() => ({})),
            getRecognizedSpeechPage: async index => contents[index] ? { items: contents[index] } : null,
        },
        lastLocation: null,
        renderer: { getContents: () => [{ index: active, doc: docs[active] }] },
    }
    const context = vm.createContext({
        NodeFilter: docs[0].defaultView.NodeFilter,
        fixedLayout: true,
        speechNavigationDepth: 0,
        view: reader,
        currentContent: () => reader.renderer.getContents()[0],
        whenFixedPageRendered: async () => {},
        clearSpeechMark: () => {},
        markFixedLayoutSpeech: range => marks.push({ index: active, text: range.toString() }),
        post: (type, payload) => replies.push({ type, payload }),
        segmenterFor: () => new Intl.Segmenter('en', { granularity: 'sentence' }),
    })
    const cfi = vm.runInContext(`(() => { ${cfiSource}
        return { fake, joinIndir, fromRange, parse, toRange, compare }
    })()`, context)
    context.EpubCFI = cfi
    reader.getCFI = (index, range) => cfi.joinIndir(cfi.fake.fromIndex(index), cfi.fromRange(range))
    reader.resolveCFI = value => {
        const parts = cfi.parse(value)
        const index = cfi.fake.toIndex((parts.parent ?? parts).shift())
        return { index, anchor: doc => cfi.toRange(doc, parts) }
    }
    reader.goTo = async target => {
        const resolved = typeof target === 'number' ? { index: target } : reader.resolveCFI(target)
        active = resolved.index
        reader.lastLocation = resolved.anchor ? { range: resolved.anchor(docs[active]), cfi: target } : null
        return resolved
    }
    vm.runInContext(source, context)
    const navStart = bridge.indexOf('// [fromCfi] starts reading')
    const markEnd = bridge.indexOf('\nfunction clearSpeechMark', navStart)
    vm.runInContext(bridge.slice(navStart, markEnd), context)
    return { context, reader, docs, replies, marks }
}

test('PDF shell and detached OCR keep exact CFI offsets while marks are drawn and redrawn', async () => {
    const shell = await readFile(new URL('../src/main/assets/pdf-page.html', import.meta.url), 'utf8')
    const doc = new JSDOM(shell).window.document
    const items = ['A ', 'notebook', ' ', 'on', ' ', 'a', ' ', 'shelf', '.'].map(str => ({ str }))
    const layer = doc.querySelector('.textLayer')
    for (const { str } of items) {
        const span = doc.createElement('span')
        span.textContent = str
        layer.append(span)
    }
    const end = doc.createElement('div')
    end.className = 'endOfContent'
    layer.append(end)
    const h = recognizedHarness([[{ text: 'Placeholder.' }]])
    const detached = h.context.recognizedSpeechDocument(doc, { items })
    const cfi = vm.runInContext(`(() => { ${cfiSource}
        return { fromRange, parse, toRange }
    })()`, h.context)
    const marks = doc.querySelector('.vayana-marks')
    assert.equal(layer.previousElementSibling, marks)
    assert.equal(detached.querySelector('.textLayer').previousElementSibling.className, 'vayana-marks')
    Object.defineProperty(marks, 'offsetWidth', { value: 100 })
    marks.getBoundingClientRect = () => ({ left: 0, top: 0, width: 100 })
    const draw = vm.createContext({
        FixedMarkLayerClass: 'vayana-marks', fixedPageColors: null,
        activeAnnotationsList: [], fixedSearchQuery: null,
        fixedSpeechMark: { doc, range: { getClientRects: () => [{ left: 1, top: 2, width: 12, height: 5 }] } },
        markColor: color => color, SpeechHighlightColor: 'yellow',
    })
    const begin = bridge.indexOf('function fixedMarkLayer(doc)')
    const finish = bridge.indexOf('function markFixedLayoutSpeech(range)', begin)
    vm.runInContext(bridge.slice(begin, finish), draw)

    const verify = () => {
        for (const [source, target] of [[doc, detached], [detached, doc]]) {
            const spans = source.querySelectorAll('.textLayer span')
            const selected = source.createRange()
            selected.setStart(spans[1].firstChild, 0)
            selected.setEnd(spans[7].firstChild, 5)
            const selectionCfi = cfi.fromRange(selected)
            assert.equal(selectionCfi, 'epubcfi(/4/6,/4/1:0,/16/1:5)')
            const resolved = cfi.toRange(target, cfi.parse(selectionCfi))
            assert.equal(resolved.toString(), 'notebook on a shelf')
            assert.equal(resolved.startContainer.data, 'notebook')
            assert.equal(resolved.startOffset, 0)
            assert.equal(resolved.endContainer.data, 'shelf')
            assert.equal(resolved.endOffset, 5)

            const checkpoint = source.createRange()
            checkpoint.setStart(spans[8].firstChild, 1)
            checkpoint.collapse(true)
            const checkpointCfi = cfi.fromRange(checkpoint)
            assert.equal(checkpointCfi, 'epubcfi(/4/6/18/1:1)')
            const restored = cfi.toRange(target, cfi.parse(checkpointCfi))
            assert.equal(restored.collapsed, true)
            assert.equal(restored.startContainer.data, '.')
            assert.equal(restored.startOffset, 1)
        }
    }
    verify()
    draw.drawFixedLayoutMarks(doc, 0)
    assert.equal(marks.children.length, 1)
    verify()
    const firstMark = marks.firstElementChild
    draw.drawFixedLayoutMarks(doc, 0)
    assert.equal(layer.previousElementSibling, marks)
    assert.equal(marks.children.length, 1)
    assert.notEqual(marks.firstElementChild, firstMark)
    verify()
})

test('recognized sentences span pages with exact highlight and replay locators', async () => {
    const h = recognizedHarness([
        [{ text: 'Start. She crossed the threshold and' }, { text: '14', margin: true }],
        [{ text: '15', margin: true }, { text: 'stepped into the hall. Then she waited.' }],
    ])
    await h.context.startSpeech(1, null)
    const first = h.replies.find(event => event.type === 'reply').payload
    assert.deepEqual(Array.from(first.sentences, sentence => sentence.text), [
        'Start.', 'She crossed the threshold and stepped into the hall.',
    ])
    const spanning = first.sentences[1]
    assert.equal(h.reader.resolveCFI(spanning.startCfi).index, 0)
    assert.equal(h.reader.resolveCFI(spanning.resumeCfi).index, 1)
    const firstWord = spanning.text.indexOf('crossed')
    await h.context.markSpeech(spanning.id, firstWord, firstWord + 7)
    assert.deepEqual(h.marks.at(-1), { index: 0, text: 'crossed' })
    const word = spanning.text.indexOf('stepped')
    await h.context.markSpeech(spanning.id, word, word + 7)
    assert.deepEqual(h.marks.at(-1), { index: 1, text: 'stepped' })

    await h.context.nextSpeechChunk(2, first.sectionIndex)
    const next = h.replies.find(event => event.type === 'reply' && event.payload.requestId === 2).payload
    assert.deepEqual(Array.from(next.sentences, sentence => sentence.text), ['Then she waited.'])

    await h.context.startSpeech(4, spanning.startCfi, next.sentences[0].resumeCfi)
    const earlier = h.replies.find(event => event.type === 'reply' && event.payload.requestId === 4).payload
    assert.equal(earlier.sentences[0].mayAdvanceFurthest, false)

    await h.context.startSpeech(3, spanning.resumeCfi, spanning.resumeCfi)
    const replay = h.replies.find(event => event.type === 'reply' && event.payload.requestId === 3).payload
    assert.equal(replay.resumeFailed, undefined)
    assert.equal(replay.sentences[0].text, spanning.text)
    assert.equal(replay.sentences[0].startCfi, spanning.startCfi)
    assert.equal(replay.sentences[0].resumeCfi, spanning.resumeCfi)
})

test('a failed look-ahead page is retried without losing the unread sentence', async () => {
    const h = recognizedHarness([
        [{ text: 'A sentence continues' }],
        [{ text: 'across pages. The next sentence.' }],
    ])
    await h.context.startSpeech(1, null)
    const first = h.replies.find(event => event.type === 'reply').payload
    const getPage = h.reader.book.getRecognizedSpeechPage
    let fail = true
    h.reader.book.getRecognizedSpeechPage = async index => {
        if (fail && index === 1) throw new Error('page unavailable')
        return getPage(index)
    }
    await h.context.nextSpeechChunk(2, first.sectionIndex)
    const failed = h.replies.find(event => event.type === 'reply' && event.payload.requestId === 2).payload
    assert.equal(failed.navigationFailed, true)
    assert.equal(failed.endOfBook, false)
    fail = false
    await h.context.nextSpeechChunk(3, first.sectionIndex)
    const retried = h.replies.find(event => event.type === 'reply' && event.payload.requestId === 3).payload
    assert.equal(retried.sentences[0].text, 'The next sentence.')
})

test('a failed initial OCR look-ahead reports retryable navigation failure, not a stale checkpoint', async () => {
    const h = recognizedHarness([
        [{ text: 'A sentence continues' }],
        [{ text: 'on the next page.' }],
    ])
    const getPage = h.reader.book.getRecognizedSpeechPage
    h.reader.book.getRecognizedSpeechPage = async index => {
        if (index === 1) throw new Error('page unavailable')
        return getPage(index)
    }
    await h.context.startSpeech(1, null)
    const failed = h.replies.find(event => event.type === 'reply').payload
    assert.equal(failed.navigationFailed, true)
    assert.equal(failed.resumeFailed, undefined)
    assert.equal(failed.endOfBook, false)
})

test('cancelling OCR look-ahead stops extraction without publishing stale speech', async () => {
    const h = recognizedHarness([
        [{ text: 'A sentence continues' }],
        [{ text: 'on the next page.' }],
    ])
    const getPage = h.reader.book.getRecognizedSpeechPage
    let release
    h.reader.book.getRecognizedSpeechPage = index => index === 1
        ? new Promise(resolve => { release = async () => resolve(await getPage(index)) })
        : getPage(index)
    const navigation = h.context.startSpeech(71, null)
    while (!release) await new Promise(resolve => setImmediate(resolve))
    h.context.cancelSpeechNavigation(71)
    await release()
    await navigation
    assert.equal(h.replies.find(event => event.type === 'reply').payload.stale, true)
    assert.equal(vm.runInContext('speech.index', h.context), -1)
    assert.equal(vm.runInContext('speech.sentences.size', h.context), 0)
})

test('one recognized sentence can span several pages including a blank page and a broken word', async () => {
    const h = recognizedHarness([
        [{ text: 'An inter-' }],
        [{ text: 'national story continues' }],
        [],
        [{ text: 'through the final page. Another sentence.' }],
    ])
    await h.context.startSpeech(1, null)
    const first = h.replies.find(event => event.type === 'reply').payload
    assert.deepEqual(Array.from(first.sentences, sentence => sentence.text), [
        'An international story continues through the final page.',
    ])
    const spanning = first.sentences[0]
    assert.equal(h.reader.resolveCFI(spanning.resumeCfi).index, 3)
    await h.context.startSpeech(2, spanning.resumeCfi)
    const resumed = h.replies.find(event => event.type === 'reply' && event.payload.requestId === 2).payload
    assert.equal(resumed.sentences[0].text, spanning.text)
    assert.equal(resumed.sentences[0].startCfi, spanning.startCfi)
    await h.context.nextSpeechChunk(3, resumed.sectionIndex)
    const next = h.replies.find(event => event.type === 'reply' && event.payload.requestId === 3).payload
    assert.equal(next.sentences[0].text, 'Another sentence.')
})

test('abbreviations at a page edge retain their sentence context and source highlights', async () => {
    for (const [prefix, suffix, expected] of [
        ['Dr.', 'Smith arrived. Next.', 'Dr Smith arrived.'],
        ['Examples e.g.', 'garden plants. Next.', 'Examples for example garden plants.'],
    ]) {
        const h = recognizedHarness([[{ text: prefix }], [{ text: suffix }]])
        await h.context.startSpeech(1, null)
        const chunk = h.replies.find(event => event.type === 'reply').payload
        assert.equal(chunk.sentences[0].text, expected)
        const offset = expected.indexOf('arrived') >= 0 ? expected.indexOf('arrived') : expected.indexOf('garden')
        const word = expected.slice(offset).split(' ')[0].replace('.', '')
        await h.context.markSpeech(chunk.sentences[0].id, offset, offset + word.length)
        assert.deepEqual(h.marks.at(-1), { index: 1, text: word })
    }
})

test('a late cross-page highlight cannot undo a newer narration navigation', async () => {
    const h = recognizedHarness([
        [{ text: 'A sentence continues' }],
        [{ text: 'onto another page. Next.' }],
    ])
    await h.context.startSpeech(1, null)
    const first = h.replies.find(event => event.type === 'reply').payload
    const spanning = first.sentences[0]
    const goTo = h.reader.goTo
    let release
    h.reader.goTo = target => target === 1
        ? new Promise(resolve => { release = async () => resolve(await goTo(target)) })
        : goTo(target)
    const offset = spanning.text.indexOf('another')
    const mark = h.context.markSpeech(spanning.id, offset, offset + 7)
    await Promise.resolve()
    const replay = h.context.startSpeech(2, spanning.startCfi)
    await release()
    await mark
    await replay
    assert.equal(h.reader.renderer.getContents()[0].index, 0)
    assert.equal(h.marks.length, 0)
    assert.equal(h.replies.find(event => event.type === 'reply' && event.payload.requestId === 2).payload.resumeFailed, undefined)
})

test('recognized page transitions preserve genuine paragraphs and completed sentences', async () => {
    for (const [paragraph, firstPage, expected] of [
        [true, 'Paragraph without punctuation', ['Paragraph without punctuation']],
        [false, 'A complete sentence.', ['A complete sentence.']],
    ]) {
        const h = recognizedHarness([
            [{ text: firstPage }],
            [{ text: 'A new sentence.', paragraph }],
        ])
        await h.context.startSpeech(1, null)
        const first = h.replies.find(event => event.type === 'reply').payload
        assert.deepEqual(Array.from(first.sentences, sentence => sentence.text), expected)
        await h.context.nextSpeechChunk(2, first.sectionIndex)
        const next = h.replies.find(event => event.type === 'reply' && event.payload.requestId === 2).payload
        assert.equal(next.sentences[0].text, 'A new sentence.')
        assert.equal(next.sentences[0].paragraphBefore, paragraph)
    }
})

test('four recognized pages retain sentence and paragraph boundaries across chunks', async () => {
    const h = recognizedHarness([
        [{ text: '1', margin: true }, { text: 'One. A sentence runs' }],
        [{ text: '2', margin: true }, { text: 'across pages. Third sentence.' }],
        [{ text: '3', margin: true }, { text: 'Fourth sentence.' }],
        [{ text: '4', margin: true }, { text: 'A new paragraph without punctuation', paragraph: true }],
    ])
    await h.context.startSpeech(1, null)
    let chunk = h.replies.find(event => event.type === 'reply').payload
    const collected = [...chunk.sentences]
    for (let request = 2; request <= 4; request++) {
        await h.context.nextSpeechChunk(request, chunk.sectionIndex)
        chunk = h.replies.find(event => event.type === 'reply' && event.payload.requestId === request).payload
        collected.push(...chunk.sentences)
    }
    assert.deepEqual(collected.map(sentence => sentence.text), [
        'One.', 'A sentence runs across pages.', 'Third sentence.', 'Fourth sentence.',
        'A new paragraph without punctuation',
    ])
    assert.deepEqual(collected.map(sentence => sentence.paragraphBefore), [false, false, false, false, true])
})

test('ChapterReview v1 skips silent rows without changing visible text, anchors or paragraph highlights', () => {
    const { sentences, document, context } = setup(
        '<body data-chapter-review="1"><p>Before.</p>' +
        '<h1 id="dedication" data-cr-silent="1">Dedication</h1>' +
        '<p data-cr-silent="1">For <em>the reader</em>.</p>' +
        '<p data-cr-silent="0">After.</p><p data-cr-silent="1">Index</p></body>')
    assert.deepEqual(Array.from(sentences, s => s.text), ['Before.', 'After.'])
    assert.equal(sentences[1].paragraphBefore, true)
    assert.equal(document.getElementById('dedication').textContent, 'Dedication')
    assert.equal(document.querySelector('em').textContent, 'the reader')
    const ranges = vm.runInContext('speech.sentences', context)
    for (const s of sentences) assert.equal(ranges.get(s.id).range.toString(), s.text)
    assert.equal(setup('<body data-chapter-review="1"><p data-cr-silent="1">Index</p></body>').sentences.length, 0)
})

test('silence flags require a recognized book format and do not change PDF narration', () => {
    const text = '<p data-cr-silent="1">Keep me.</p><p class="review-silent" id="review-0">Still audible.</p>'
    for (const { sentences } of [setup(text), setup('<body data-chapter-review="2">' + text),
        setup('<body data-chapter-review="1">' + text, { fixedLayout: true })]) {
        assert.deepEqual(Array.from(sentences, s => s.text), ['Keep me.', 'Still audible.'])
    }
})

test('resuming TTS inside a silent dedication advances to the next spoken paragraph', async () => {
    const h = resumeHarness()
    h.docs[0].body.setAttribute('data-chapter-review', '1')
    h.docs[0].body.innerHTML = '<p data-cr-silent="1">Dedication.</p>' +
        '<p data-cr-silent="1">For you.</p><p>Start here.</p>'
    await h.context.startSpeech(42, 'cfi:0:3')
    const reply = h.replies.find(event => event.type === 'reply').payload
    assert.equal(reply.resumeFailed, undefined)
    assert.equal(reply.requiresOverlay, false)
    assert.equal(reply.sentences[0].text, 'Start here.')
})
