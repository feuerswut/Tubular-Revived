// Structural checks for a slop rule set. Mirrors schema/rules.schema.json and the app's limits
// (SlopRuleSet.kt). Shared by sign-rules.js and plugin.js.
'use strict'

const FIELDS = ['title', 'text', 'channelName', 'channelUrl', 'description', 'url', 'durationSeconds',
    'viewCount', 'uploadAgeDays', 'isShort', 'channelVerified', 'aiLabel', 'category',
    'channelAgeDays', 'uploadsPerWeek', 'surface']
const OPS = ['regex', 'contains', 'eq', 'in', 'lt', 'gt']
const LIMITS = { rules: 500, channels: 20000, pattern: 300, conditions: 8, bytes: 1024 * 1024 }

function checkRuleSet(rs) {
    const errors = []
    const err = m => errors.push(m)
    if (!rs || typeof rs !== 'object') return ['not an object']
    if (rs.schemaVersion !== 1) err('schemaVersion must be 1')
    if (!Number.isInteger(rs.version) || rs.version < 1) err('version must be a positive integer')
    if (typeof rs.issuedAt !== 'string' || isNaN(Date.parse(rs.issuedAt))) err('issuedAt must be an ISO date-time')
    const t = rs.thresholds || {}
    if (typeof t.badge !== 'number' || typeof t.hide !== 'number' || t.badge <= 0 || t.hide < t.badge)
        err('thresholds.badge/hide must be numbers with 0 < badge <= hide')
    if (!Array.isArray(rs.rules)) err('rules must be an array')
    else {
        if (rs.rules.length > LIMITS.rules) err(`more than ${LIMITS.rules} rules`)
        const ids = new Set()
        rs.rules.forEach((r, i) => {
            const at = `rules[${i}]`
            if (typeof r.id !== 'string' || !/^[a-z0-9][a-z0-9._-]{0,63}$/.test(r.id)) err(`${at}.id invalid`)
            else if (ids.has(r.id)) err(`${at}.id duplicate ${r.id}`)
            else ids.add(r.id)
            if (typeof r.weight !== 'number' || Math.abs(r.weight) > 100) err(`${at}.weight must be a number in [-100,100]`)
            if (!Array.isArray(r.conditions) || !r.conditions.length || r.conditions.length > LIMITS.conditions)
                return err(`${at}.conditions must have 1..${LIMITS.conditions} entries`)
            r.conditions.forEach((c, j) => {
                const cat = `${at}.conditions[${j}]`
                if (!FIELDS.includes(c.field)) err(`${cat}.field unknown: ${c.field}`)
                if (!OPS.includes(c.op)) err(`${cat}.op unknown: ${c.op}`)
                if (c.op === 'regex') {
                    if (typeof c.value !== 'string' || c.value.length > LIMITS.pattern) err(`${cat}.value must be a pattern <= ${LIMITS.pattern} chars`)
                    else try { new RegExp(c.value, 'iu') } catch (e) { err(`${cat}.value does not compile: ${e.message}`) }
                }
                if ((c.op === 'lt' || c.op === 'gt') && typeof c.value !== 'number') err(`${cat}.value must be a number`)
                if (c.op === 'in' && !Array.isArray(c.value)) err(`${cat}.value must be an array`)
            })
        })
    }
    if (rs.channels !== undefined) {
        if (typeof rs.channels !== 'object' || Array.isArray(rs.channels)) err('channels must be an object')
        else if (Object.keys(rs.channels).length > LIMITS.channels) err(`more than ${LIMITS.channels} channels`)
    }
    return errors
}

module.exports = { checkRuleSet, LIMITS, FIELDS, OPS }
