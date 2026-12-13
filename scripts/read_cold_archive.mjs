// Node.js 22+. Read the recovery phrase from stdin, write one authenticated record to stdout.
// An optional second line supplies the Argon2id passphrase (requires Node with crypto.argon2Sync).
import * as crypto from "node:crypto"
import { openSync, readFileSync, readSync, closeSync } from "node:fs"
import { once } from "node:events"

const [words, password] = readFileSync(0, "utf8").split(/\r?\n/)
const normalizedWords = words.trim().toLowerCase().split(/\s+/).join(" ")
const seed = crypto.pbkdf2Sync(normalizedWords, "mnemonic", 2048, 64, "sha512")
const derive = (secret, salt, info) => Buffer.from(crypto.hkdfSync("sha256", secret, salt, info, 32))
const raw = password ? crypto.argon2Sync("argon2id", {
    message: Buffer.from(password.normalize("NFKD")), nonce: seed, memory: 65536,
    passes: 3, parallelism: 1, tagLength: 32
}) : derive(seed, Buffer.alloc(32), "EVCOLD01-X25519")
const key = crypto.createPrivateKey({
    key: Buffer.concat([Buffer.from("302e020100300506032b656e04220420", "hex"), raw]),
    type: "pkcs8", format: "der"
})
const pub = crypto.createPublicKey(key).export({ type: "spki", format: "der" }).subarray(-32)
if (process.argv[2] === "--public") {
    process.stdout.write(pub.toString("hex"))
    process.exit(0)
}
const fd = openSync(process.argv[2], "r")
try {
    function read(pos, n, allowEof = false) {
        const data = Buffer.alloc(n)
        const got = readSync(fd, data, 0, n, pos)
        if (allowEof && got === 0) return null
        if (got !== n) throw Error("Truncated archive")
        return data
    }
    const header = read(0, 72)
    if (header.toString("ascii", 0, 8) !== "EVCOLD01" || !pub.equals(header.subarray(40))) throw Error("Bad recipient")
    const shared = crypto.diffieHellman({
        privateKey: key, publicKey: crypto.createPublicKey({
            key: Buffer.concat([Buffer.from("302a300506032b656e032100", "hex"), header.subarray(8, 40)]),
            type: "spki", format: "der"
        })
    })
    let offset = 72
    let found = false
    while (true) {
        const prefix = read(offset, 24, true)
        if (prefix === null) break
        const size = Number(prefix.readBigUInt64BE(16))
        if (!(size > 0 && size <= 2 ** 40)) throw Error("Bad length")
        if (prefix.toString("hex", 0, 16) !== process.argv[3].replaceAll("-", "").toLowerCase()) {
            offset += 24 + size + 16 * Math.ceil(size / 65536)
            continue
        }
        found = true
        const info = Buffer.concat([prefix, Buffer.alloc(8)])
        info.writeBigUInt64BE(BigInt(offset), 24)
        const dek = derive(shared, header, info)
        for (let i = 0; i * 65536 < size; i++) {
            const nonce = Buffer.alloc(12)
            nonce.writeUInt32BE(i, 8)
            const cipher = crypto.createDecipheriv("chacha20-poly1305", dek, nonce, { authTagLength: 16 })
            const block = read(offset + 24 + i * 65552, Math.min(65536, size - i * 65536) + 16)
            cipher.setAAD(Buffer.concat([header, info, nonce]))
            cipher.setAuthTag(block.subarray(-16))
            const plain = Buffer.concat([cipher.update(block.subarray(0, -16)), cipher.final()])
            if (!process.stdout.write(plain)) await once(process.stdout, "drain")
        }
        break
    }
    if (!found) throw Error("UUID not found")
} finally {
    closeSync(fd)
}
