package dev.pranav.applock.data.repository

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dev.pranav.applock.core.utils.SecurityUtils

/**
 * Repository for managing application preferences and settings.
 * Handles all SharedPreferences operations with proper separation of concerns.
 */
class PreferencesRepository(context: Context) {

    private val appContext: Context = context.applicationContext

    private val appLockPrefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME_APP_LOCK, Context.MODE_PRIVATE)

    private val settingsPrefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME_SETTINGS, Context.MODE_PRIVATE)

    // Face unlock data lives in its own file, excluded from backups (see res/xml/*backup*.xml)
    private val facePrefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME_FACE, Context.MODE_PRIVATE)

    // ---- Face unlock ----

    /** Face unlock switched on in Settings (only used when a face is enrolled). */
    fun isFaceUnlockEnabled(): Boolean = facePrefs.getBoolean(KEY_FACE_ENABLED, false)
    fun setFaceUnlockEnabled(enabled: Boolean) = facePrefs.edit { putBoolean(KEY_FACE_ENABLED, enabled) }

    /** Ask for a blink before unlocking, so a photo can't unlock. */
    fun isFaceBlinkRequired(): Boolean = facePrefs.getBoolean(KEY_FACE_BLINK, true)
    fun setFaceBlinkRequired(required: Boolean) = facePrefs.edit { putBoolean(KEY_FACE_BLINK, required) }

    /** Enrolled face templates (one embedding per captured frame). */
    fun getFaceTemplates(): List<FloatArray> {
        val raw = facePrefs.getString(KEY_FACE_TEMPLATES, null) ?: return emptyList()
        return raw.split(';').mapNotNull { part ->
            runCatching {
                val bytes = android.util.Base64.decode(part, android.util.Base64.NO_WRAP)
                val buf = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
                FloatArray(buf.remaining()).also { buf.get(it) }
            }.getOrNull()?.takeIf { it.isNotEmpty() }
        }
    }

    fun setFaceTemplates(templates: List<FloatArray>) {
        val raw = templates.joinToString(";") { t ->
            val buf = java.nio.ByteBuffer.allocate(t.size * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            buf.asFloatBuffer().put(t)
            android.util.Base64.encodeToString(buf.array(), android.util.Base64.NO_WRAP)
        }
        facePrefs.edit(commit = true) { putString(KEY_FACE_TEMPLATES, raw) }
    }

    fun hasFaceEnrolled(): Boolean = facePrefs.contains(KEY_FACE_TEMPLATES) && getFaceTemplates().isNotEmpty()

    /** Remove the saved face and switch face unlock off. */
    fun clearFace() {
        facePrefs.edit(commit = true) {
            remove(KEY_FACE_TEMPLATES)
            putBoolean(KEY_FACE_ENABLED, false)
        }
    }

    fun setPassword(password: String) {
        val salt = SecurityUtils.generateSalt()
        val saltedHash = SecurityUtils.hashPassword(password, salt)
        appLockPrefs.edit(commit = true) {
            putString(KEY_PASSWORD, saltedHash)
            putInt(KEY_PIN_LENGTH, password.length)
        }
    }

    /** Length of the PIN (0 = not known yet; learned on the next correct entry). */
    fun getPinLength(): Int = appLockPrefs.getInt(KEY_PIN_LENGTH, 0)

    // Private notifications: locked apps only show "New on <app>" (optional)
    fun isPrivateNotificationsEnabled(): Boolean = settingsPrefs.getBoolean(KEY_PRIVATE_NOTIFICATIONS, false)
    fun setPrivateNotificationsEnabled(enabled: Boolean) =
        settingsPrefs.edit { putBoolean(KEY_PRIVATE_NOTIFICATIONS, enabled) }

    /** Private notifications: show sender + first few words (full text only after unlocking). */
    fun isNotificationPreviewEnabled(): Boolean = settingsPrefs.getBoolean(KEY_NOTIFICATION_PREVIEW, false)
    fun setNotificationPreviewEnabled(enabled: Boolean) =
        settingsPrefs.edit { putBoolean(KEY_NOTIFICATION_PREVIEW, enabled) }

    /** Chat/group names whose notifications are always shown normally. */
    fun getNotificationExceptions(): Set<String> =
        settingsPrefs.getStringSet(KEY_NOTIFICATION_EXCEPTIONS, emptySet())?.toSet() ?: emptySet()
    fun setNotificationExceptions(names: Set<String>) =
        settingsPrefs.edit { putStringSet(KEY_NOTIFICATION_EXCEPTIONS, names) }

    fun getPassword(): String? {
        return appLockPrefs.getString(KEY_PASSWORD, null)
    }

    fun validatePassword(input: String): Boolean {
        val stored = getPassword()
        if (stored.isNullOrBlank()) return false

        val sanitizedInput = SecurityUtils.sanitizePassword(input)

        if (SecurityUtils.isSaltedHash(stored)) {
            val ok = SecurityUtils.verifyPassword(sanitizedInput, stored)
            // Remember the PIN length so the keypad can stop (and unlock) at the right digit
            if (ok && getPinLength() != input.length) {
                appLockPrefs.edit { putInt(KEY_PIN_LENGTH, input.length) }
            }
            return ok
        }

        if (stored == input || stored == sanitizedInput) {
            setPassword(sanitizedInput)
            return true
        }

        return false
    }

    fun setPattern(pattern: String) {
        appLockPrefs.edit(commit = true) { putString(KEY_PATTERN, pattern) }
    }

    fun getPattern(): String? {
        return appLockPrefs.getString(KEY_PATTERN, null)
    }

    fun validatePattern(inputPattern: String): Boolean {
        val storedPattern = getPattern()
        return storedPattern != null && inputPattern == storedPattern
    }

    fun setLockType(lockType: String) {
        settingsPrefs.edit(commit = true) { putString(KEY_LOCK_TYPE, lockType) }
    }

    fun getLockType(): String {
        return settingsPrefs.getString(KEY_LOCK_TYPE, LOCK_TYPE_PIN) ?: LOCK_TYPE_PIN
    }

    fun setBiometricAuthEnabled(enabled: Boolean) {
        settingsPrefs.edit { putBoolean(KEY_BIOMETRIC_AUTH_ENABLED, enabled) }
    }

    private fun hasBiometrics(): Boolean = runCatching {
        androidx.biometric.BiometricManager.from(appContext).canAuthenticate(
            androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
        ) == androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS
    }.getOrDefault(false)

    fun isBiometricAuthEnabled(): Boolean {
        // Fingerprint/face unlock is on by default when the phone has one set up
        return settingsPrefs.getBoolean(KEY_BIOMETRIC_AUTH_ENABLED, hasBiometrics())
    }

    fun setUseMaxBrightness(enabled: Boolean) {
        settingsPrefs.edit { putBoolean(KEY_USE_MAX_BRIGHTNESS, enabled) }
    }

    fun shouldUseMaxBrightness(): Boolean {
        return settingsPrefs.getBoolean(KEY_USE_MAX_BRIGHTNESS, false)
    }

    fun setDisableHaptics(enabled: Boolean) {
        settingsPrefs.edit { putBoolean(KEY_DISABLE_HAPTICS, enabled) }
    }

    fun shouldDisableHaptics(): Boolean {
        return settingsPrefs.getBoolean(KEY_DISABLE_HAPTICS, false)
    }

    fun setShowSystemApps(enabled: Boolean) {
        settingsPrefs.edit { putBoolean(KEY_SHOW_SYSTEM_APPS, enabled) }
    }

    fun shouldShowSystemApps(): Boolean {
        return settingsPrefs.getBoolean(KEY_SHOW_SYSTEM_APPS, false)
    }

    fun setAntiUninstallEnabled(enabled: Boolean) {
        settingsPrefs.edit { putBoolean(KEY_ANTI_UNINSTALL, enabled) }
    }

    fun isAntiUninstallEnabled(): Boolean {
        return settingsPrefs.getBoolean(KEY_ANTI_UNINSTALL, false)
    }

    fun setProtectEnabled(enabled: Boolean) {
        settingsPrefs.edit { putBoolean(KEY_APPLOCK_ENABLED, enabled) }
    }

    fun isProtectEnabled(): Boolean {
        return settingsPrefs.getBoolean(KEY_APPLOCK_ENABLED, DEFAULT_PROTECT_ENABLED)
    }

    fun setUnlockTimeDuration(minutes: Int) {
        settingsPrefs.edit { putInt(KEY_UNLOCK_TIME_DURATION, minutes) }
    }

    /**
     * How long an app stays unlocked after leaving it, in SECONDS (0 = lock immediately,
     * Int.MAX_VALUE = until screen off). Older versions stored minutes; those carry over.
     */
    fun getUnlockDurationSeconds(): Int {
        if (settingsPrefs.contains(KEY_UNLOCK_SECONDS)) return settingsPrefs.getInt(KEY_UNLOCK_SECONDS, 60)
        val minutes = getUnlockTimeDuration()
        return if (minutes >= 10_000) Int.MAX_VALUE else minutes * 60
    }

    fun setUnlockDurationSeconds(seconds: Int) {
        settingsPrefs.edit { putInt(KEY_UNLOCK_SECONDS, seconds) }
    }

    fun getUnlockTimeDuration(): Int {
        return settingsPrefs.getInt(KEY_UNLOCK_TIME_DURATION, DEFAULT_UNLOCK_DURATION)
    }

    fun setAutoUnlockEnabled(enabled: Boolean) {
        settingsPrefs.edit { putBoolean(KEY_AUTO_UNLOCK, enabled) }
    }

    fun isAutoUnlockEnabled(): Boolean {
        return settingsPrefs.getBoolean(KEY_AUTO_UNLOCK, false)
    }

    fun setBackendImplementation(backend: BackendImplementation) {
        settingsPrefs.edit { putString(KEY_BACKEND_IMPLEMENTATION, backend.name) }
    }

    fun getBackendImplementation(): BackendImplementation {
        val backend = settingsPrefs.getString(
            KEY_BACKEND_IMPLEMENTATION,
            // Usage Stats by default: UPI/payment apps refuse payments while a
            // non-Play-Store Accessibility service is on.
            BackendImplementation.USAGE_STATS.name
        )
        return try {
            BackendImplementation.valueOf(backend ?: BackendImplementation.ACCESSIBILITY.name)
        } catch (_: IllegalArgumentException) {
            BackendImplementation.ACCESSIBILITY
        }
    }

    fun isShowCommunityLink(): Boolean {
        return !settingsPrefs.getBoolean(KEY_COMMUNITY_LINK_SHOWN, false)
    }

    fun setCommunityLinkShown(shown: Boolean) {
        settingsPrefs.edit { putBoolean(KEY_COMMUNITY_LINK_SHOWN, shown) }
    }

    fun isShowDonateLink(context: Context): Boolean {
        return settingsPrefs.getBoolean(KEY_SHOW_DONATE_LINK, false)
    }

    fun setShowDonateLink(context: Context, show: Boolean) {
        settingsPrefs.edit { putBoolean(KEY_SHOW_DONATE_LINK, show) }
    }

    fun isLoggingEnabled(): Boolean {
        return settingsPrefs.getBoolean(KEY_LOGGING_ENABLED, false)
    }

    fun setLoggingEnabled(enabled: Boolean) {
        settingsPrefs.edit { putBoolean(KEY_LOGGING_ENABLED, enabled) }
    }

    companion object {
        private const val PREFS_NAME_APP_LOCK = "app_lock_prefs"
        private const val PREFS_NAME_SETTINGS = "app_lock_settings"
        private const val PREFS_NAME_FACE = "face_unlock"
        private const val KEY_FACE_ENABLED = "face_enabled"
        private const val KEY_FACE_BLINK = "face_blink_required"
        private const val KEY_FACE_TEMPLATES = "face_templates"

        private const val KEY_PASSWORD = "password"
        private const val KEY_PIN_LENGTH = "pin_length"
        private const val KEY_UNLOCK_SECONDS = "unlock_duration_seconds"
        private const val KEY_PRIVATE_NOTIFICATIONS = "private_notifications"
        private const val KEY_NOTIFICATION_EXCEPTIONS = "notification_exceptions"
        private const val KEY_NOTIFICATION_PREVIEW = "notification_preview"
        private const val KEY_PATTERN = "pattern"
        private const val KEY_BIOMETRIC_AUTH_ENABLED = "use_biometric_auth"
        private const val KEY_DISABLE_HAPTICS = "disable_haptics"
        private const val KEY_USE_MAX_BRIGHTNESS = "use_max_brightness"
        private const val KEY_ANTI_UNINSTALL = "anti_uninstall"
        private const val KEY_UNLOCK_TIME_DURATION = "unlock_time_duration"
        private const val KEY_BACKEND_IMPLEMENTATION = "backend_implementation"
        private const val KEY_COMMUNITY_LINK_SHOWN = "community_link_shown"
        private const val KEY_SHOW_DONATE_LINK = "show_donate_link"
        private const val KEY_LOGGING_ENABLED = "logging_enabled"
        private const val LAST_VERSION_CODE = "last_version_code"
        private const val KEY_APPLOCK_ENABLED = "applock_enabled"
        private const val KEY_AUTO_UNLOCK = "auto_unlock"
        private const val KEY_SHOW_SYSTEM_APPS = "show_system_apps"
        private const val KEY_LOCK_TYPE = "lock_type"

        private const val DEFAULT_PROTECT_ENABLED = true
        private const val DEFAULT_UNLOCK_DURATION = 1 // minutes; 0 = lock immediately (re-locked when e.g. Gallery opened the video player)

        const val LOCK_TYPE_PIN = "pin"
        const val LOCK_TYPE_PATTERN = "pattern"
        const val LOCK_TYPE_PASSWORD = "password"
    }
}
