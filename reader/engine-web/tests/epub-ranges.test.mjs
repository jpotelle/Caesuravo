import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import vm from 'node:vm'
import { test } from 'node:test'

const source = await readFile(new URL('../src/main/assets/bridge.js', import.meta.url), 'utf8')
const factory = source.slice(source.indexOf('function nativeRangeFile'), source.indexOf('async function open('))
const size = 512 * 1024 * 1024 + 96

function open(fetch, length = size, type = 'application/epub+zip') {
    const context = vm.createContext({
        fetch, AndroidBridge: { bookInfo: () => JSON.stringify({ type, size: length }) },
    })
    vm.runInContext(factory, context)
    return context.nativeRangeFile('https://appassets.androidplatform.net/book/current')
}

test('a large EPUB reads just the requested ZIP blocks and shares concurrent requests', async () => {
    const requests = []
    const file = open(async (_, options) => {
        const [, begin, end] = /^bytes=(\d+)-(\d+)$/.exec(options.headers.Range).map(Number)
        requests.push([begin, end])
        assert.equal(options.cache, 'no-store')
        assert.ok(end - begin < 65536)
        return { status: 206, arrayBuffer: () => Uint8Array.from({ length: end - begin + 1 }, (_, i) => begin + i).buffer }
    })
    const read = async (a, b) => Array.from(new Uint8Array(await file.slice(a, b).arrayBuffer()))
    assert.deepEqual(await Promise.all([read(0, 2), read(2, 4)]), [[0, 1], [2, 3]])
    assert.deepEqual(await read(-3), [93, 94, 95])
    assert.deepEqual(await read(65535, 65537), [255, 0])
    assert.deepEqual(await read(size, size), [])
    assert.deepEqual(requests, [[0, 65535], [size - 96, size - 1], [65535, 65536]])
    for (let i = 1; i <= 8; i++) await read(i * 65536, i * 65536 + 1)
    await read(0, 1)
    assert.equal(requests.filter(([begin]) => begin === 0).length, 2)
})

test('failed blocks can retry and an ignored Range never buffers the entire EPUB', async () => {
    let count = 0
    const file = open(async () => {
        count++
        if (count === 1) return { status: 200, arrayBuffer: () => assert.fail('full download') }
        return { status: 206, arrayBuffer: () => new ArrayBuffer(count === 2 ? 5 : 65536) }
    })
    await assert.rejects(file.slice(0, 4).arrayBuffer(), /range fetch failed/)
    await assert.rejects(file.slice(0, 4).arrayBuffer(), /expected 65536/)
    assert.equal((await file.slice(0, 4).arrayBuffer()).byteLength, 4)
    assert.equal(open(null, 1024), null)
    assert.equal(open(null, size, 'application/octet-stream'), null)
})
