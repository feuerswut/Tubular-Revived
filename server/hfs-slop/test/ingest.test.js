'use strict'
// Run: node --test server/hfs-slop/test/
const test = require('node:test')
const assert = require('node:assert')
const fs = require('fs')
const os = require('os')
const path = require('path')
const { Readable } = require('stream')
const { checkBatch } = require('../lib/ingest-check')
const { createMiddleware } = require('../plugin')

const video = n => ({ serviceId: 0, url: `https://www.youtube.com/watch?v=v${n}`, title: `t${n}`, aiLabel: 'UNKNOWN' })
const item = n => ({ surface: 'search', video: video(n), slopScore: 0, matchedRules: [], ruleSetVersion: 1 })
const batch = (n = 50) => ({
    schemaVersion: 2,
    app: { name: 'Tubular-Revived', version: '0.29.4' },
    ruleSet: { active: 1, source: 'bundled', applied: [1], errors: [] },
    items: Array.from({ length: n }, (_, i) => item(i)),
})

test('valid batch passes', () => assert.strictEqual(checkBatch(batch()), null))

test('sample batch written by the app unit test passes', t => {
    const p = path.join(__dirname, '../../../app/build/slop-sample-batch.json')
    if (!fs.existsSync(p)) return t.skip('run :app:testDebugUnitTest first')
    assert.strictEqual(checkBatch(JSON.parse(fs.readFileSync(p, 'utf8'))), null)
})

test('identifiers and linkage fields are rejected', () => {
    for (const [k, v] of [['installToken', '0f8c9a52-3b1e-4c2d-9a7b-1234567890ab'], ['sentAtHour', '2026-12-18T15:00:00Z'], ['events', []]])
        assert.match(checkBatch({ ...batch(), [k]: v }), /not allowed/)
    const b = batch()
    b.items[0].contextUrl = 'https://www.youtube.com/watch?v=src'
    assert.match(checkBatch(b), /contextUrl not allowed/)
    const c = batch()
    c.items[0].position = 3
    assert.match(checkBatch(c), /position not allowed/)
})

test('old schema, feed/page surfaces and NOT_LABELED are rejected', () => {
    assert.match(checkBatch({ ...batch(), schemaVersion: 1 }), /schemaVersion/)
    for (const s of ['feed', 'page']) {
        const b = batch()
        b.items[0].surface = s
        assert.match(checkBatch(b), /surface invalid/)
    }
    const b = batch()
    b.items[0].video.aiLabel = 'NOT_LABELED'
    assert.match(checkBatch(b), /aiLabel invalid/)
})

test('small batches and duplicates are rejected', () => {
    assert.match(checkBatch(batch(49)), /items must have 50/)
    assert.strictEqual(checkBatch(batch(5), { minItems: 5 }), null)
    const b = batch()
    b.items[1] = item(0)
    assert.match(checkBatch(b), /duplicate/)
})

test('rule-set error codes must be fixed codes', () => {
    const b = batch()
    b.ruleSet.errors = ['Bad signature at /data/user/0/...']
    assert.match(checkBatch(b), /errors\[0\]/)
    b.ruleSet.errors = ['bad_signature', 'http_404']
    assert.strictEqual(checkBatch(b), null)
})

function setup(cfg = {}) {
    const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'antislop-'))
    const conf = { accessKey: '', retentionDays: 90, maxBodyKb: 1024, minItems: 50, logRequests: false, ...cfg }
    const { middleware } = createMiddleware({ id: 'tubular-antislop', storageDir: dir, getConfig: k => conf[k], log: () => {} })
    return { dir, middleware }
}

function ctxFor(p, method = 'GET', body = '', headers = {}) {
    const ctx = {
        path: p, method, state: {}, headers: {}, stopped: false,
        req: Readable.from(body ? [Buffer.from(body)] : []),
        get: h => headers[h] || '',
        set(k, v) { this.headers[k] = v },
        stop() { this.stopped = true },
    }
    return ctx
}

const BASE = '/~/plugins/tubular-antislop/v1'

test('ingest stores the batch with the day only, no delete route, no alias', async () => {
    const { dir, middleware } = setup()
    const ok = ctxFor(BASE + '/ingest', 'POST', JSON.stringify(batch()))
    await middleware(ok)
    assert.strictEqual(ok.status, 204)
    assert.strictEqual(ok.state.dontLog, true)
    const files = fs.readdirSync(path.join(dir, 'ingest'))
    assert.strictEqual(files.length, 1)
    const line = JSON.parse(fs.readFileSync(path.join(dir, 'ingest', files[0]), 'utf8').trim())
    assert.deepStrictEqual(Object.keys(line), ['receivedDay', 'batch'])
    assert.match(line.receivedDay, /^\d{4}-\d{2}-\d{2}$/)

    for (const p of [BASE + '/delete', '/~/tubular-antislop/v1/ingest', '/slop/v1/ingest', '/~/plugins/tubular-antislop/x']) {
        const c = ctxFor(p, 'POST', '{}')
        await middleware(c)
        assert.strictEqual(c.stopped, false, p)
    }
})

test('invalid batch is rejected with 422, rules 404 until published', async () => {
    const { middleware } = setup()
    const bad = ctxFor(BASE + '/ingest', 'POST', JSON.stringify(batch(10)))
    await middleware(bad)
    assert.strictEqual(bad.status, 422)
    const rules = ctxFor(BASE + '/rules')
    await middleware(rules)
    assert.strictEqual(rules.status, 404)
})

test('access key is enforced when configured', async () => {
    const { middleware } = setup({ accessKey: 'k' })
    const no = ctxFor(BASE + '/ingest', 'POST', JSON.stringify(batch()))
    await middleware(no)
    assert.strictEqual(no.status, 403)
    const yes = ctxFor(BASE + '/ingest', 'POST', JSON.stringify(batch()), { 'X-Slop-Key': 'k' })
    await middleware(yes)
    assert.strictEqual(yes.status, 204)
})
