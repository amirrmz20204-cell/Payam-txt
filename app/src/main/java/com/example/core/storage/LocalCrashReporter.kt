package com.example.core.storage

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Strictly opt-in, strictly local-only crash reporter.
 *
 * SECURITY RATIONALE:
 * - Zero Firebase Crashlytics, zero Sentry, zero third-party telemetry, zero network upload.
 * - Disabled by default; records ONLY if the user explicitly opts in via Security Center.
 * - Sanitizes stack traces to avoid accidental message plaintext leakage.
 */
class LocalCrashReporter(
    private val crashLogDao: CrashLogDao,
    private val preferences: SecurityPreferences
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun installHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            if (preferences.settings.value.localCrashReportingOptIn) {
                runCatching {
                    val stack = throwable.stackTrace.take(15).joinToString("\n") { it.toString() }
                    scope.launch {
                        crashLogDao.insert(
                            LocalCrashLogEntity(
                                timestamp = System.currentTimeMillis(),
                                component = thread.name.take(32),
                                summary = throwable.javaClass.simpleName,
                                stackTrace = stack
                            )
                        )
                    }
                }
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    fun recordDiagnosticEvent(component: String, summary: String, detail: String = "") {
        if (!preferences.settings.value.localCrashReportingOptIn) return
        scope.launch {
            crashLogDao.insert(
                LocalCrashLogEntity(
                    timestamp = System.currentTimeMillis(),
                    component = component.take(40),
                    summary = summary.take(120),
                    stackTrace = detail.take(1000)
                )
            )
        }
    }
}
