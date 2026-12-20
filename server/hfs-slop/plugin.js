'use strict'
// HFS (rejetto HTTP File Server) plugin "tubular-antislop" for Tubular-Revived's slop filter.
// Canonical base path only (no alias): /~/plugins/tubular-antislop/
//   GET  /~/plugins/tubular-antislop/v1/rules   -> signed rule set (storage/rules.signed.json, from tools/sign-rules.js)
//   POST /~/plugins/tubular-antislop/v1/ingest  -> anonymous batch (schema/ingest.schema.json), stored as JSONL
// See README.md. Batches carry no identifier; no client IP, headers or exact time are stored, and
// request logging is off for these routes. There is no delete route: nothing identifies a contributor.

exports.version = 2
exports.apiRequired = 9
exports.description = 'Signed slop rule sets + anonymous ingestion API for Tubular-Revived'
exports.repo = 'feuerswut/hfs-tubular-antislop'

const PLUGIN_ID = 'tubular-antislop'

exports.config = {
    accessKey: { type: 'string', defaultValue: '', label: 'Access key',
        helperText: 'If set, ingest requires header X-Slop-Key with this value. It ships inside the app, so it is not a secret.' },
    retentionDays: { type: 'number', defaultValue: 90, min: 1, label: 'Retention (days)',
        helperText: 'Must match docs/privacy.html' },
    maxBodyKb: { type: 'number', defaultValue: 1024, min: 16, label: 'Max request size (KiB)' },
    minItems: { type: 'number', defaultValue: 50, min: 1, label: 'Minimum items per batch',
        helperText: 'Smaller batches are rejected. Must not be above the app\'s batch size (50).' },
    logRequests: { type: 'boolean', defaultValue: false, label: 'Log requests to these routes',
        helperText: 'Keep off: the privacy statement promises no request logging' },
}

/**
 * Builds the middleware. Separate from init so that tests can drive it with a fake ctx.
 * @param {{ id?: string, storageDir: string, getConfig: (k: string) => any, log: (...a: any[]) => void }} api
 */
function createMiddleware(api) {
    const fs = require('fs')
    const path = require('path')
    const crypto = require('crypto')
    const { checkBatch } = require('./lib/ingest-check')

    const ingestDir = path.join(api.storageDir, 'ingest')
    const rulesFile = path.join(api.storageDir, 'rules.signed.json')
    fs.mkdirSync(ingestDir, { recursive: true })
    const base = `/~/plugins/${api.id || PLUGIN_ID}`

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

    const today = () => new Date().toISOString().slice(0, 10)

    function purgeOld() {
        const keepMs = api.getConfig('retentionDays') * 86400000
        const cutoff = new Date(Date.now() - keepMs).toISOString().slice(0, 10)
        for (const f of fs.readdirSync(ingestDir))
            if (/^\d{4}-\d{2}-\d{2}\.jsonl$/.test(f) && f.slice(0, 10) < cutoff) {
                fs.unlinkSync(path.join(ingestDir, f))
                api.log('slop: retention purge', f)
            }
    }

    async function middleware(ctx) {
        if (!ctx.path.startsWith(base + '/')) return
        const route = ctx.path.slice(base.length)
        if (route !== '/v1/rules' && route !== '/v1/ingest') return // e.g. the plugin's public files
        if (!api.getConfig('logRequests')) ctx.state.dontLog = true
        ctx.set('Cache-Control', 'no-store')
        try {
            if (route === '/v1/rules') {
                if (ctx.method !== 'GET') return reply(ctx, 405)
                if (!fs.existsSync(rulesFile)) return reply(ctx, 404, 'no rule set published')
                ctx.type = 'application/json'
                return reply(ctx, 200, fs.readFileSync(rulesFile))
            }
            if (ctx.method !== 'POST') return reply(ctx, 405)
            if (!keyOk(ctx)) return reply(ctx, 403)
            let batch
            try { batch = JSON.parse(await readBody(ctx)) } catch (e) { return reply(ctx, e.status || 400, 'bad json') }
            const err = checkBatch(batch, { minItems: api.getConfig('minItems') })
            if (err) return reply(ctx, 422, err)
            // stored: the UTC day of receipt + the validated batch; never IP, headers or exact time
            const day = today()
            fs.appendFileSync(path.join(ingestDir, day + '.jsonl'), JSON.stringify({ receivedDay: day, batch }) + '\n')
            return reply(ctx, 204)
        } catch (e) {
            api.log('slop: error', e && e.message)
            return reply(ctx, e.status || 500)
        }
    }

    return { middleware, purgeOld, base }
}

exports.createMiddleware = createMiddleware

exports.init = api => {
    const { middleware, purgeOld } = createMiddleware(api)
    purgeOld()
    api.setInterval(purgeOld, 6 * 3600 * 1000)
    return { middleware }
}
