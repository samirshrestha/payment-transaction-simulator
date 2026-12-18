package terminal.domain

/**
 * One EMV data field in Tag-Length-Value form. [tag] and [value] are hex strings.
 * A conceptual stand-in: no real card or EMV kernel produces these.
 */
data class Tlv(val tag: String, val value: String) {
    /** Length in bytes (two hex characters per byte). */
    val length: Int get() = value.length / 2
}

/** The fields read from one card presentment. */
data class CardData(val fields: List<Tlv>) {
    fun valueOf(tag: String): String? = fields.firstOrNull { it.tag == tag }?.value
}

/** Published EMV tag numbers. */
object EmvTag {
    const val AID = "4F"
    const val PAN = "5A"
    const val EXPIRY = "5F24" // YYMMDD
    const val CRYPTOGRAM = "9F26"
    const val CVM_RESULTS = "9F34"
    const val POS_ENTRY_MODE = "9F39" // 07 contactless, 05 contact chip
}
