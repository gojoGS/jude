package dev.jude.assistant.ui.backup

/** Callbacks grouped so the screen takes one parameter instead of a dozen. */
internal data class BackupActions(
    val backupNow: () -> Unit = {},
    val restore: () -> Unit = {},
    val retry: () -> Unit = {},
    val setWeekly: (Boolean) -> Unit = {},
    val chooseFolder: () -> Unit = {},
    val confirmPhoneOnly: () -> Unit = {},
    val cancelPhoneOnly: () -> Unit = {},
    val cancelChoose: () -> Unit = {},
    val saveAs: (String) -> Unit = {},
    val share: (PendingBackup) -> Unit = {},
    val cancelPreview: () -> Unit = {},
    val applyReplace: () -> Unit = {},
    val applyMerge: () -> Unit = {},
    val dismissProblem: () -> Unit = {},
)
