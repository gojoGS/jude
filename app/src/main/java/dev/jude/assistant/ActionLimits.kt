package dev.jude.assistant

/**
 * Phone-side copy of the confirmation caps the model schema advertises.
 *
 * The app does not put `:contracts` on its runtime classpath (that would drag the serialization
 * runtime into the APK for a handful of integers), so `ContractLinkTest` pins every value here to
 * `dev.jude.contracts.ConfirmLimits`. Change both together; the test fails otherwise.
 */
internal object ActionLimits {
    const val TITLE_MIN = 1
    const val TITLE_MAX = 80
    const val KIND_MAX = 24
    const val MESSAGE_MAX = 300
    const val NOTE_MAX = 200
    const val ALLOW_LABEL_MAX = 24
    const val FIELDS_MAX = 8
    const val FIELD_LABEL_MIN = 1
    const val FIELD_LABEL_MAX = 24
    const val FIELD_VALUE_MIN = 1
    const val FIELD_VALUE_MAX = 160
}
