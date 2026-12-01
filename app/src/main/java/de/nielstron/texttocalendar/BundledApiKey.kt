package de.nielstron.texttocalendar

import java.util.Base64

/** Key obfuscation only. Project permissions and spending limits enforce access. */
object BundledApiKey {
    val value: String
        get() {
            val data = Base64.getDecoder().decode(BuildConfig.BUNDLED_KEY_DATA)
            val mask = Base64.getDecoder().decode(BuildConfig.BUNDLED_KEY_MASK)
            return ByteArray(data.size) {
                (data[it].toInt() xor mask[it].toInt()).toByte()
            }.toString(Charsets.UTF_8)
        }
}
