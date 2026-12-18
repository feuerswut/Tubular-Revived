#!/usr/bin/env node
// Sign a slop rule set with Ed25519.
// Usage: node sign-rules.js <rules.json> <private-key.pem> <out rules.signed.json>
// Rollback protection: refuses to sign unless rules.version is greater than the version in an
// existing <out> file. Copy <out> to the plugin storage dir (see README) to publish it.
'use strict'
const crypto = require('crypto')
const fs = require('fs')
const { checkRuleSet, LIMITS } = require('./rules-check')

const [rulesPath, keyPath, outPath] = process.argv.slice(2)
if (!rulesPath || !keyPath || !outPath) {
    console.error('usage: node sign-rules.js <rules.json> <private-key.pem> <out.json>')
    process.exit(2)
}
const payload = fs.readFileSync(rulesPath) // signed exactly as stored, no re-serialisation
if (payload.length > LIMITS.bytes) fail(`rule set larger than ${LIMITS.bytes} bytes`)
const rules = JSON.parse(payload.toString('utf8'))
const errors = checkRuleSet(rules)
if (errors.length) fail('invalid rule set:\n  ' + errors.join('\n  '))

if (fs.existsSync(outPath)) {
    const prev = JSON.parse(fs.readFileSync(outPath, 'utf8'))
    const prevVersion = JSON.parse(Buffer.from(prev.payload, 'base64').toString('utf8')).version
    if (!(rules.version > prevVersion))
        fail(`version ${rules.version} must be greater than the previously signed ${prevVersion}`)
}

const key = crypto.createPrivateKey(fs.readFileSync(keyPath))
const raw = crypto.createPublicKey(key).export({ type: 'spki', format: 'der' }).subarray(-32)
const envelope = {
    format: 'slop-rules-signed/1',
    keyId: crypto.createHash('sha256').update(raw).digest('hex').slice(0, 16),
    version: rules.version, // informational only; the app trusts the signed payload
    payload: payload.toString('base64'),
    signature: crypto.sign(null, payload, key).toString('base64'),
}
fs.writeFileSync(outPath, JSON.stringify(envelope, null, 1) + '\n')
console.log(`signed version ${rules.version} with key ${envelope.keyId} -> ${outPath}`)

function fail(msg) {
    console.error(msg)
    process.exit(1)
}
