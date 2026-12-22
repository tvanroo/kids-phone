package org.kidsphone

import com.google.i18n.phonenumbers.NumberParseException
import com.google.i18n.phonenumbers.PhoneNumberUtil
import com.google.i18n.phonenumbers.PhoneNumberUtil.PhoneNumberFormat

internal val internationalNumber=Regex("""\+[1-9][0-9]{7,14}""")

/** Never infer a child's home region from the roaming network or device locale. */
internal object ContactNumber {
    private val util by lazy { PhoneNumberUtil.getInstance() }
    private val input = Regex("""\+?[0-9 ().-]+""")
    private val prefix = Regex("""^00[ .-]*(?=[1-9])""")

    fun region(country: String?, approved: List<String>): String? {
        if (country in util.supportedRegions) return country
        val votes = approved.distinct().mapNotNull { raw ->
            parse(raw, null)?.let { util.getRegionCodeForNumber(it) }?.takeIf { it in util.supportedRegions }
        }
        return votes.groupingBy { it }.eachCount().entries.firstOrNull { it.value > votes.size / 2 }?.key
    }

    private fun parse(raw: String, country: String?) = try {
        val text = prefix.replaceFirst(raw.trim(), "+")
        if (input.matches(text)) util.parse(text, country) else null
    } catch (_: NumberParseException) { null }

    fun normalize(raw: String, country: String?): String? {
        val parsed = parse(raw, country) ?: return null
        if (!util.isPossibleNumber(parsed)) return null
        return util.format(parsed, PhoneNumberFormat.E164).takeIf(internationalNumber::matches)
    }

    fun display(number: String): String {
        val parsed = parse(number, null) ?: return number
        return util.format(parsed, PhoneNumberFormat.INTERNATIONAL)
    }

    fun hint(country: String?) = if (country == null) "Include + and the country code"
        else "Home · $country (+${util.getCountryCodeForRegion(country)})"
}
