package app.netlify.ringiva.ui.screens.keypad

import android.content.ClipboardManager

/**
 * Cleans clipboard text into a dialable phone number, or null when the
 * clipboard does not hold a phone number.
 *
 * Rules (from the user's ask): strip spaces, dashes, brackets and dots;
 * keep a single leading '+' and digits. The text must contain nothing
 * but number characters (a pasted sentence such as "Meeting room 402"
 * is not a number, even though it contains digits). A number needs
 * 3-15 digits (E.164 allows at most 15; 3 covers short codes like 100).
 * Pure function — unit-tested in DialNumberClipboardTest.
 */
fun sanitizePastedNumber(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    if (!trimmed.all {
            it.isDigit() || it == '+' || it == ' ' || it == '-' ||
                it == '(' || it == ')' || it == '.'
        }
    ) return null
    val digits = trimmed.filter { it.isDigit() }
    if (digits.length !in 3..15) return null
    return (if (trimmed.trimStart('(', ' ').startsWith("+")) "+" else "") + digits
}

/** Reads the clipboard and returns a dialable number, or null. */
fun readClipboardNumber(clipboard: ClipboardManager): String? {
    if (!clipboard.hasPrimaryClip()) return null
    val text = clipboard.primaryClip?.getItemAt(0)?.text?.toString() ?: return null
    return sanitizePastedNumber(text)
}
