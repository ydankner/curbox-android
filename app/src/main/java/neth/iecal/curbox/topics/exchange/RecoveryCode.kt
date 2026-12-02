package neth.iecal.curbox.topics.exchange

/**
 * Shows the 32 byte recovery key as groups of letters and digits that are easy to copy by hand.
 * Uses Crockford's base32 alphabet, which leaves out I, L, O and U.
 */
object RecoveryCode {
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

    fun format(key: ByteArray): String {
        val sb = StringBuilder()
        var buffer = 0
        var bits = 0
        for (b in key) {
            buffer = (buffer shl 8) or (b.toInt() and 0xff)
            bits += 8
            while (bits >= 5) {
                sb.append(ALPHABET[(buffer shr (bits - 5)) and 31])
                bits -= 5
            }
        }
        if (bits > 0) sb.append(ALPHABET[(buffer shl (5 - bits)) and 31])
        return sb.chunked(4).joinToString("-")
    }

    /** Returns null when the code is mistyped. Accepts lowercase, spaces, and O for 0. */
    fun parse(code: String): ByteArray? {
        val clean = code.uppercase()
            .replace('O', '0').replace('I', '1').replace('L', '1')
            .filter { it != '-' && !it.isWhitespace() }
        if (clean.length != 52) return null
        val out = java.io.ByteArrayOutputStream()
        var buffer = 0
        var bits = 0
        for (c in clean) {
            val value = ALPHABET.indexOf(c)
            if (value < 0) return null
            buffer = (buffer shl 5) or value
            bits += 5
            if (bits >= 8) {
                out.write((buffer shr (bits - 8)) and 0xff)
                bits -= 8
            }
        }
        val bytes = out.toByteArray()
        return if (bytes.size == 32) bytes else null
    }
}
