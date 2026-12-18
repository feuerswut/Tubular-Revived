#!/usr/bin/env node
// Generate the Ed25519 key pair used to sign slop rule sets.
// Usage: node keygen.js [private-key-out.pem]
// Keep the private key OFFLINE (not on the HFS host). Pin the printed public key in the app:
//   app/src/main/res/values/slop.xml -> slop_rules_public_key
'use strict'
const crypto = require('crypto')
const fs = require('fs')

const out = process.argv[2] || 'slop-signing-key.pem'
if (fs.existsSync(out)) {
    console.error(`refusing to overwrite ${out}`)
    process.exit(1)
}
const { publicKey, privateKey } = crypto.generateKeyPairSync('ed25519')
fs.writeFileSync(out, privateKey.export({ type: 'pkcs8', format: 'pem' }), { mode: 0o600 })
const raw = publicKey.export({ type: 'spki', format: 'der' }).subarray(-32)
const keyId = crypto.createHash('sha256').update(raw).digest('hex').slice(0, 16)
console.log(`private key written to ${out}`)
console.log(`public key (base64, pin in app): ${raw.toString('base64')}`)
console.log(`keyId: ${keyId}`)
