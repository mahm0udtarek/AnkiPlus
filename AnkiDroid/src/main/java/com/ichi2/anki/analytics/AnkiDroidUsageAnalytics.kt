// SPDX-FileCopyrightText: 2026 Ashish Yadav <mailtoashish693@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.analytics

import android.app.Application
import android.content.Context
import com.ichi2.anki.common.analytics.Analytics
import com.ichi2.anki.common.analytics.AnalyticsEvent
import com.ichi2.anki.common.analytics.UsageAnalytics
import timber.log.Timber

/**
 * CardPlus does not collect usage analytics. The upstream GA4 client, measurement ID and
 * API secret were removed: nothing is built, stored or sent. This object only keeps the
 * [Analytics] call sites across the code base valid, and every function does nothing.
 */
internal object AnkiDroidUsageAnalytics : UsageAnalytics {
    const val PREF_ANALYTICS_OPTIN = UsageAnalytics.PREF_ANALYTICS_OPTIN

    /** Always empty: no preference change is reported anywhere. */
    val reportablePreferences: Set<String> = emptySet()

    /** Always false. There is no switch to turn analytics on. */
    val isEnabled: Boolean = false

    fun initialize(context: Context) {
        Timber.i("Usage analytics are not part of CardPlus")
        // Keeps the uncaught exception handler chain as before; it forwards to a no-op
        AnalyticsExceptionHandler.install(this::sendAnalyticsException)
    }

    override fun sendAnalyticsScreenView(screen: Any) = Unit

    override fun sendAnalyticsScreenView(screenName: String) = Unit

    override fun send(event: AnalyticsEvent) = Unit

    override fun sendAnalyticsException(
        t: Throwable,
        fatal: Boolean,
    ) = Unit
}

/** Wires up the do-nothing [Analytics] implementation. */
context(application: Application)
fun initializeAnalytics() {
    AnkiDroidUsageAnalytics.initialize(application)
    Analytics.setAnalytics(AnkiDroidUsageAnalytics)
}
