'use strict'
// Private HFS (rejetto HTTP File Server) plugin for Tubular-Revived's slop filter.
//   GET  <prefix>/rules   -> signed rule set (storage/rules.signed.json, produced by tools/sign-rules.js)
//   POST <prefix>/ingest  -> opt-in ingestion batch (schema/ingest.schema.json), stored as JSONL
//   POST <prefix>/delete  -> { installToken } deletes everything stored for that token
// See README.md. No client IP or headers are stored; request logging is off for these routes.

exports.version = 1
exports.apiRequired = 9
exports.description = 'Private slop rule-set + ingestion API for Tubular-Revived'
exports.repo = ''

exports.config = {
    prefix: { type: 'string', defaultValue: '/slop/v1', label: 'URL prefix', helperText: 'Base path of the API' },
    accessKey: { type: 'string', defaultValue: '', label: 'Access key',
        helperText: 'If set, ingest/delete require header X-Slop-Key with this value' },
    retentionDays: { type: 'number', defaultValue: 90, min: 1, label: 'Retention (days)',
        helperText: 'Must match docs/privacy.html' },
    maxBodyKb: { type: 'number', defaultValue: 1024, min: 16, label: 'Max request size (KiB)' },
    perTokenPerHour: { type: 'number', defaultValue: 120, min: 1, label: 'Max ingest requests per token per hour' },
    logRequests: { type: 'boolean', defaultValue: false, label: 'Log requests to these routes',
        helperText: 'Keep off: the privacy statement promises no request logging' },
}

exports.init = api => {
    const fs = require('fs')
    const path = require('path')
    const crypto = require('crypto')
    const { checkBatch, UUID4 } = require('./lib/ingest-check')

    const dir = api.storageDir
    const ingestDir = path.join(dir, 'ingest')
    const rulesFile = path.join(dir, 'rules.signed.json')
    fs.mkdirSync(ingestDir, { recursive: true })

    const rate = new Map() // token -> { hour, count }, memory only

    function keyOk(ctx) {
        const want = String(api.getConfig('accessKey') || '')
        if (!want) return true
        const got = Buffer.from(String(ctx.get('X-Slop-Key') || ''))
        const exp = Buffer.from(want)
        return got.length === exp.length && crypto.timingSafeEqual(got, exp)
    }

    function readBody(ctx) {
        const max = api.getConfig('maxBodyKb') * 1024
        return new Promise((resolve, reject) => {
            const chunks = []
            let size = 0
            ctx.req.on('data', c => {
                size += c.length
                if (size > max) {
                    reject(Object.assign(new Error('too large'), { status: 413 }))
                    ctx.req.destroy()
                } else chunks.push(c)
            })
            ctx.req.on('end', () => resolve(Buffer.concat(chunks).toString('utf8')))
            ctx.req.on('error', reject)
        })
    }

    function reply(ctx, status, body) {
        ctx.status = status
        if (body !== undefined) ctx.body = body
        ctx.stop()
    }

    const dayFile = date => path.join(ingestDir, date.toISOString().slice(0, 10) + '.jsonl')

    function purgeOld() {
        const keepMs = api.getConfig('retentionDays') * 86400000
        const cutoff = new Date(Date.now() - keepMs).toISOString().slice(0, 10)
        for (const f of fs.readdirSync(ingestDir))
            if (/^\d{4}-\d{2}-\d{2}\.jsonl$/.test(f) && f.slice(0, 10) < cutoff) {
                fs.unlinkSync(path.join(ingestDir, f))
                api.log('slop: retention purge', f)
            }
    }

    function deleteToken(token) {
        let removed = 0
        for (const f of fs.readdirSync(ingestDir)) {
            if (!f.endsWith('.jsonl')) continue
            const p = path.join(ingestDir, f)
            const lines = fs.readFileSync(p, 'utf8').split('\n').filter(Boolean)
            const keep = lines.filter(l => {
                try { return JSON.parse(l).batch.installToken !== token } catch { return true }
            })
            if (keep.length !== lines.length) {
                removed += lines.length - keep.length
                const tmp = p + '.tmp'
                fs.writeFileSync(tmp, keep.length ? keep.join('\n') + '\n' : '')
                fs.renameSync(tmp, p)
            }
        }
        return removed
    }

    purgeOld()
    api.setInterval(purgeOld, 6 * 3600 * 1000)

    return {
        async middleware(ctx) {
            const prefix = String(api.getConfig('prefix') || '/slop/v1').replace(/\/+$/, '')
            if (!ctx.path.startsWith(prefix + '/')) return
            if (!api.getConfig('logRequests')) ctx.state.dontLog = true
            const route = ctx.path.slice(prefix.length)
            ctx.set('Cache-Control', 'no-store')
            try {
                if (route === '/rules' && ctx.method === 'GET') {
                    if (!fs.existsSync(rulesFile)) return reply(ctx, 404, 'no rule set published')
                    ctx.type = 'application/json'
                    return reply(ctx, 200, fs.readFileSync(rulesFile))
                }
                if (route === '/ingest' && ctx.method === 'POST') {
                    if (!keyOk(ctx)) return reply(ctx, 403)
                    let batch
                    try { batch = JSON.parse(await readBody(ctx)) } catch (e) { return reply(ctx, e.status || 400, 'bad json') }
                    const err = checkBatch(batch)
                    if (err) return reply(ctx, 422, err)
                    const hour = Math.floor(Date.now() / 3600000)
                    const r = rate.get(batch.installToken)
                    if (r && r.hour === hour && r.count >= api.getConfig('perTokenPerHour')) return reply(ctx, 429)
                    rate.set(batch.installToken, { hour, count: r && r.hour === hour ? r.count + 1 : 1 })
                    if (rate.size > 100000) rate.clear()
                    // stored: receive time (server clock, hour precision) + the validated batch; never IP/headers
                    const receivedAtHour = new Date(hour * 3600000).toISOString()
                    fs.appendFileSync(dayFile(new Date()), JSON.stringify({ receivedAtHour, batch }) + '\n')
                    return reply(ctx, 204)
                }
                if (route === '/delete' && ctx.method === 'POST') {
                    if (!keyOk(ctx)) return reply(ctx, 403)
                    let body
                    try { body = JSON.parse(await readBody(ctx)) } catch (e) { return reply(ctx, e.status || 400, 'bad json') }
                    if (!body || typeof body.installToken !== 'string' || !UUID4.test(body.installToken))
                        return reply(ctx, 422, 'installToken must be a UUIDv4')
                    const removed = deleteToken(body.installToken)
                    rate.delete(body.installToken)
                    api.log('slop: deletion request processed, records removed:', removed)
                    return reply(ctx, 204)
                }
                return reply(ctx, 404)
            } catch (e) {
                api.log('slop: error', e && e.message)
                return reply(ctx, e.status || 500)
            }
        },
    }
}
