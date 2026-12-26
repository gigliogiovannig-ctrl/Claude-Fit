package it.giglio.claudefit.domain

/** Decide a quale voce di "Cosa collegare" appartiene una notifica. */
object NotificationRules {
    private val APPS = mapOf(
        "com.whatsapp" to LinkItem.WHATSAPP,
        "com.whatsapp.w4b" to LinkItem.WHATSAPP,
        "org.telegram.messenger" to LinkItem.TELEGRAM,
        "org.telegram.messenger.web" to LinkItem.TELEGRAM,
        "com.instagram.android" to LinkItem.INSTAGRAM,
        "com.facebook.katana" to LinkItem.FACEBOOK,
        "com.facebook.lite" to LinkItem.FACEBOOK,
        "com.facebook.orca" to LinkItem.FACEBOOK,
        "com.google.android.gm" to LinkItem.EMAIL,
        "com.microsoft.office.outlook" to LinkItem.EMAIL,
    )

    /** [category] è la categoria Android della notifica; una chiamata resta tale anche se arriva da WhatsApp. */
    fun classify(packageName: String, category: String?, smsPackage: String?): LinkItem = when {
        category == "call" || category == "missed_call" -> LinkItem.CALLS
        packageName in APPS -> APPS.getValue(packageName)
        packageName == smsPackage -> LinkItem.SMS
        category == "email" -> LinkItem.EMAIL
        else -> LinkItem.OTHER_APPS
    }
}
