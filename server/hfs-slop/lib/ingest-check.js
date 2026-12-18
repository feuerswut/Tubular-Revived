// Strict validator for ingestion batches; mirrors schema/ingest.schema.json.
// Unknown properties are rejected so that nothing outside the privacy statement can be stored.
'use strict'

const UUID4 = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/
const DAY = /^\d{4}-\d{2}-\d{2}$/
const AI_LABELS = ['UNKNOWN', 'NOT_LABELED', 'ALTERED_OR_SYNTHETIC']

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
const num = (v, at, opt) => {
    if (v === undefined && opt) return
    if (typeof v !== 'number' || !isFinite(v)) throw new Invalid(`${at} must be a number`)
}
const bool = (v, at) => {
    if (v !== undefined && typeof v !== 'boolean') throw new Invalid(`${at} must be a boolean`)
}
const arr = (v, at, max, each, opt) => {
    if (v === undefined && opt) return
    if (!Array.isArray(v) || v.length > max) throw new Invalid(`${at} must be an array <= ${max}`)
    v.forEach((x, i) => each(x, `${at}[${i}]`))
}
const ruleIds = (v, at, opt) => arr(v, at, 100, (x, a) => str(x, a, 64), opt)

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

function event(e, at) {
    obj(e, at, ['type', 'surface', 'contextUrl', 'items', 'video', 'description', 'category', 'tags',
        'aiLabelText', 'channelSubscriberCount', 'slopScore', 'matchedRules'], ['type', 'surface'])
    if (e.type === 'list') {
        if (!['related', 'search', 'list'].includes(e.surface)) throw new Invalid(`${at}.surface invalid`)
        if (e.surface === 'search' && e.contextUrl !== undefined) throw new Invalid(`${at}.contextUrl not allowed for search`)
        for (const k of ['video', 'description', 'category', 'tags', 'aiLabelText', 'channelSubscriberCount', 'slopScore', 'matchedRules'])
            if (e[k] !== undefined) throw new Invalid(`${at}.${k} not allowed in list events`)
        str(e.contextUrl, `${at}.contextUrl`, 2048, true)
        arr(e.items, `${at}.items`, 200, (it, a) => {
            obj(it, a, ['position', 'video', 'slopScore', 'matchedRules'], ['position', 'video', 'slopScore', 'matchedRules'])
            int(it.position, `${a}.position`)
            video(it.video, `${a}.video`)
            num(it.slopScore, `${a}.slopScore`)
            ruleIds(it.matchedRules, `${a}.matchedRules`)
        })
    } else if (e.type === 'page') {
        if (e.surface !== 'page') throw new Invalid(`${at}.surface must be page`)
        if (e.items !== undefined || e.contextUrl !== undefined) throw new Invalid(`${at}: items/contextUrl not allowed in page events`)
        video(e.video, `${at}.video`)
        str(e.description, `${at}.description`, 2000, true)
        str(e.category, `${at}.category`, 100, true)
        arr(e.tags, `${at}.tags`, 30, (t, a) => str(t, a, 200), true)
        str(e.aiLabelText, `${at}.aiLabelText`, 200, true)
        int(e.channelSubscriberCount, `${at}.channelSubscriberCount`, true)
        num(e.slopScore, `${at}.slopScore`, true)
        ruleIds(e.matchedRules, `${at}.matchedRules`, true)
    } else throw new Invalid(`${at}.type invalid`)
}

/** @returns null if valid, else an error message */
function checkBatch(b) {
    try {
        obj(b, 'batch', ['schemaVersion', 'installToken', 'app', 'ruleSetVersion', 'sentAtHour', 'events'],
            ['schemaVersion', 'installToken', 'app', 'ruleSetVersion', 'sentAtHour', 'events'])
        if (b.schemaVersion !== 1) throw new Invalid('schemaVersion must be 1')
        if (typeof b.installToken !== 'string' || !UUID4.test(b.installToken)) throw new Invalid('installToken must be a UUIDv4')
        obj(b.app, 'app', ['name', 'version'], ['name', 'version'])
        str(b.app.name, 'app.name', 64)
        str(b.app.version, 'app.version', 64)
        int(b.ruleSetVersion, 'ruleSetVersion')
        if (typeof b.sentAtHour !== 'string' || isNaN(Date.parse(b.sentAtHour))) throw new Invalid('sentAtHour invalid')
        if (!Array.isArray(b.events) || !b.events.length || b.events.length > 200) throw new Invalid('events must have 1..200 entries')
        b.events.forEach((e, i) => event(e, `events[${i}]`))
        return null
    } catch (e) {
        if (e instanceof Invalid) return e.message
        throw e
    }
}

module.exports = { checkBatch, UUID4 }
