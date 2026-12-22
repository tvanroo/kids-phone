package org.kidsphone.launcher

import com.google.i18n.phonenumbers.NumberParseException
import com.google.i18n.phonenumbers.PhoneNumberUtil
import com.google.i18n.phonenumbers.Phonenumber.PhoneNumber.CountryCodeSource
import org.kidsphone.internationalNumber

/** Never infer sender identity from the visited network or the default SIM. */
internal object SmsAddress {
    private val util by lazy { PhoneNumberUtil.getInstance() }
    private val national=Regex("[0-9]{3,17}")

    fun atReceipt(raw:String, home:String?, sim:String?, network:String?):String? {
        if(raw.startsWith("+"))return forHistory(raw,home)
        if(home.isNullOrBlank() || !home.equals(sim,true) || !home.equals(network,true))return null
        return forHistory(raw,home)
    }

    // A stored row still has to match the exact fingerprint and current approval.
    // No radio lookup here. Moving between networks must not reclassify old rows.
    fun forHistory(raw:String, home:String?):String? {
        val explicit=internationalNumber.matches(raw)
        if(!explicit && (!national.matches(raw) || home !in util.supportedRegions))return null
        return try {
            val parsed=util.parseAndKeepRawInput(raw,if(explicit)null else home)
            if(parsed.countryCodeSource==CountryCodeSource.FROM_NUMBER_WITH_IDD ||
                util.isPossibleNumberWithReason(parsed)!=PhoneNumberUtil.ValidationResult.IS_POSSIBLE)return null
            val canonical=util.format(parsed,PhoneNumberUtil.PhoneNumberFormat.E164)
            canonical.takeIf { internationalNumber.matches(it) && (!explicit || it==raw) }
        } catch (_:NumberParseException) { null }
    }
}
