// Strict validator for ingestion batches; mirrors schema/ingest.schema.json.
// Unknown properties are rejected so that nothing outside the privacy statement can be stored.
// There is deliberately no identifier of any kind in a batch (no token, no timestamp).
'use strict'

const DAY = /^\d{4}-\d{2}-\d{2}$/
const CODE = /^[a-z0-9_]{1,40}$/
const AI_LABELS = ['UNKNOWN', 'ALTERED_OR_SYNTHETIC']
const SURFACES = ['search', 'related', 'list']
const MAX_ITEMS = 500
const DEFAULT_MIN_ITEMS = 50

class Invalid extends Error {}

function obj(v, at, allowed, required) {
    if (!v || typeof v !== 'object' || Array.isArray(v)) throw new Invalid(`${at} must be an object`)
    for (const k of Object.keys(v)) if (!allowed.includes(k)) throw new Invalid(`${at}.${k} not allowed`)
    for (const k of required) if (v[k] === undefined) throw new Invalid(`${at}.${k} required`)
}
const str = (v, at, max, opt) => {
    if (v === undefined && opt) return
    if (typeof v !== 'string' || v.length > max) throw new Invalid(`${at} must be a string <= ${max}`)
}
const int = (v, at, opt) => {
    if (v === undefined && opt) return
    if (!Number.isInteger(v) || v < 0) throw new Invalid(`${at} must be a non-negative integer`)
}
const num = (v, at) => {
    if (typeof v !== 'number' || !isFinite(v)) throw new Invalid(`${at} must be a number`)
}
const bool = (v, at) => {
    if (v !== undefined && typeof v !== 'boolean') throw new Invalid(`${at} must be a boolean`)
}
const arr = (v, at, max, each) => {
    if (!Array.isArray(v) || v.length > max) throw new Invalid(`${at} must be an array <= ${max}`)
    v.forEach((x, i) => each(x, `${at}[${i}]`))
}

function video(v, at) {
    obj(v, at, ['serviceId', 'url', 'isChannel', 'title', 'channelName', 'channelUrl', 'durationSeconds',
        'viewCount', 'uploadDate', 'isShort', 'channelVerified', 'aiLabel'], ['serviceId', 'url', 'title', 'aiLabel'])
    int(v.serviceId, `${at}.serviceId`)
    str(v.url, `${at}.url`, 2048)
    bool(v.isChannel, `${at}.isChannel`)
    str(v.title, `${at}.title`, 1000)
    str(v.channelName, `${at}.channelName`, 500, true)
    str(v.channelUrl, `${at}.channelUrl`, 2048, true)
    int(v.durationSeconds, `${at}.durationSeconds`, true)
    int(v.viewCount, `${at}.viewCount`, true)
    if (v.uploadDate !== undefined && !(typeof v.uploadDate === 'string' && DAY.test(v.uploadDate)))
        throw new Invalid(`${at}.uploadDate must be yyyy-MM-dd`)
    bool(v.isShort, `${at}.isShort`)
    bool(v.channelVerified, `${at}.channelVerified`)
    if (!AI_LABELS.includes(v.aiLabel)) throw new Invalid(`${at}.aiLabel invalid`)
}

function item(it, at) {
    obj(it, at, ['surface', 'video', 'slopScore', 'matchedRules', 'ruleSetVersion'],
        ['surface', 'video', 'slopScore', 'matchedRules', 'ruleSetVersion'])
    if (!SURFACES.includes(it.surface)) throw new Invalid(`${at}.surface invalid`)
    video(it.video, `${at}.video`)
    num(it.slopScore, `${at}.slopScore`)
    arr(it.matchedRules, `${at}.matchedRules`, 100, (x, a) => str(x, a, 64))
    int(it.ruleSetVersion, `${at}.ruleSetVersion`)
}

/**
 * @param {object} b parsed batch
 * @param {{minItems?: number}} [opts] minItems: smallest accepted batch (the client batches >= 50)
 * @returns null if valid, else an error message
 */
function checkBatch(b, opts = {}) {
    const minItems = opts.minItems ?? DEFAULT_MIN_ITEMS
    try {
        obj(b, 'batch', ['schemaVersion', 'app', 'ruleSet', 'items'], ['schemaVersion', 'app', 'ruleSet', 'items'])
        if (b.schemaVersion !== 2) throw new Invalid('schemaVersion must be 2')
        obj(b.app, 'app', ['name', 'version'], ['name', 'version'])
        str(b.app.name, 'app.name', 64)
        str(b.app.version, 'app.version', 64)
        obj(b.ruleSet, 'ruleSet', ['active', 'source', 'applied', 'errors'], ['active', 'source', 'applied', 'errors'])
        int(b.ruleSet.active, 'ruleSet.active')
        if (!['bundled', 'remote'].includes(b.ruleSet.source)) throw new Invalid('ruleSet.source invalid')
        arr(b.ruleSet.applied, 'ruleSet.applied', 10, (x, a) => int(x, a))
        arr(b.ruleSet.errors, 'ruleSet.errors', 10, (x, a) => {
            if (typeof x !== 'string' || !CODE.test(x)) throw new Invalid(`${a} must match ${CODE}`)
        })
        if (!Array.isArray(b.items) || b.items.length < minItems || b.items.length > MAX_ITEMS)
            throw new Invalid(`items must have ${minItems}..${MAX_ITEMS} entries`)
        const seen = new Set()
        b.items.forEach((it, i) => {
            item(it, `items[${i}]`)
            const key = it.video.serviceId + '|' + it.video.url
            if (seen.has(key)) throw new Invalid(`items[${i}] duplicate video`)
            seen.add(key)
        })
        return null
    } catch (e) {
        if (e instanceof Invalid) return e.message
        throw e
    }
}

module.exports = { checkBatch, MAX_ITEMS, DEFAULT_MIN_ITEMS }
