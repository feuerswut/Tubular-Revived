package org.schabi.newpipe.slop

import java.math.BigInteger
import java.security.MessageDigest

/**
 * Minimal Ed25519 signature *verification* (RFC 8032, section 5.1.7), pure Kotlin.
 *
 * The platform only provides Ed25519 from API 33 and minSdk is 23, so this small
 * reference implementation is used to verify the signed slop rule set. It is not
 * constant-time, which is fine: it only handles public data (public key, message, signature).
 */
object Ed25519 {
    private val P: BigInteger = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
    private val L: BigInteger = BigInteger.ONE.shiftLeft(252)
        .add(BigInteger("27742317777372353535851937790883648493"))
    private val D: BigInteger = BigInteger.valueOf(-121665)
        .multiply(BigInteger.valueOf(121666).modInverse(P)).mod(P)
    private val SQRT_M1: BigInteger = BigInteger.valueOf(2).modPow(
        P.subtract(BigInteger.ONE).shiftRight(2), P
    )
    private val TWO_D: BigInteger = D.shiftLeft(1).mod(P)

    /** Point in extended coordinates (X, Y, Z, T) with x = X/Z, y = Y/Z, x*y = T/Z. */
    private class Point(val x: BigInteger, val y: BigInteger, val z: BigInteger, val t: BigInteger)

    private val G: Point by lazy {
        val gy = BigInteger.valueOf(4).multiply(BigInteger.valueOf(5).modInverse(P)).mod(P)
        val gx = recoverX(gy, 0)!!
        Point(gx, gy, BigInteger.ONE, gx.multiply(gy).mod(P))
    }

    private fun add(a: Point, b: Point): Point {
        val pa = a.y.subtract(a.x).multiply(b.y.subtract(b.x)).mod(P)
        val pb = a.y.add(a.x).multiply(b.y.add(b.x)).mod(P)
        val pc = a.t.multiply(TWO_D).multiply(b.t).mod(P)
        val pd = a.z.shiftLeft(1).multiply(b.z).mod(P)
        val e = pb.subtract(pa)
        val f = pd.subtract(pc)
        val g = pd.add(pc)
        val h = pb.add(pa)
        return Point(e.multiply(f).mod(P), g.multiply(h).mod(P), f.multiply(g).mod(P), e.multiply(h).mod(P))
    }

    private fun mul(scalar: BigInteger, point: Point): Point {
        var q = Point(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO)
        var p = point
        var s = scalar
        while (s.signum() > 0) {
            if (s.testBit(0)) {
                q = add(q, p)
            }
            p = add(p, p)
            s = s.shiftRight(1)
        }
        return q
    }

    private fun equal(a: Point, b: Point): Boolean =
        a.x.multiply(b.z).subtract(b.x.multiply(a.z)).mod(P).signum() == 0 &&
            a.y.multiply(b.z).subtract(b.y.multiply(a.z)).mod(P).signum() == 0

    private fun recoverX(y: BigInteger, sign: Int): BigInteger? {
        if (y >= P) {
            return null
        }
        val y2 = y.multiply(y)
        val x2 = y2.subtract(BigInteger.ONE)
            .multiply(D.multiply(y2).add(BigInteger.ONE).modInverse(P)).mod(P)
        if (x2.signum() == 0) {
            return if (sign != 0) null else BigInteger.ZERO
        }
        var x = x2.modPow(P.add(BigInteger.valueOf(3)).shiftRight(3), P)
        if (x.multiply(x).subtract(x2).mod(P).signum() != 0) {
            x = x.multiply(SQRT_M1).mod(P)
        }
        if (x.multiply(x).subtract(x2).mod(P).signum() != 0) {
            return null
        }
        if ((if (x.testBit(0)) 1 else 0) != sign) {
            x = P.subtract(x)
        }
        return x
    }

    private fun littleEndian(bytes: ByteArray): BigInteger =
        BigInteger(1, bytes.reversedArray())

    private fun decompress(bytes: ByteArray): Point? {
        if (bytes.size != 32) {
            return null
        }
        var y = littleEndian(bytes)
        val sign = if (y.testBit(255)) 1 else 0
        y = y.clearBit(255)
        val x = recoverX(y, sign) ?: return null
        return Point(x, y, BigInteger.ONE, x.multiply(y).mod(P))
    }

    /**
     * @param publicKey raw 32-byte Ed25519 public key
     * @param message the signed bytes
     * @param signature raw 64-byte signature
     * @return whether the signature is valid
     */
    @JvmStatic
    fun verify(publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean {
        if (publicKey.size != 32 || signature.size != 64) {
            return false
        }
        val a = decompress(publicKey) ?: return false
        val rBytes = signature.copyOfRange(0, 32)
        val r = decompress(rBytes) ?: return false
        val s = littleEndian(signature.copyOfRange(32, 64))
        if (s >= L) {
            return false
        }
        val digest = MessageDigest.getInstance("SHA-512")
        digest.update(rBytes)
        digest.update(publicKey)
        digest.update(message)
        val h = littleEndian(digest.digest()).mod(L)
        return equal(mul(s, G), add(r, mul(h, a)))
    }
}
