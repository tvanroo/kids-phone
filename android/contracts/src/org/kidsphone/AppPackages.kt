package org.kidsphone

import android.content.Context

internal const val UNIFIED_PACKAGE = "app.familyphone"
internal const val LEGACY_AGENT_PACKAGE = "org.kidsphone.agent"
internal const val LEGACY_LAUNCHER_PACKAGE = "org.kidsphone.launcher"

internal fun Context.isUnifiedApp(): Boolean = packageName == UNIFIED_PACKAGE
internal fun Context.agentPackage(): String = if (isUnifiedApp()) packageName else LEGACY_AGENT_PACKAGE
internal fun Context.launcherPackage(): String = if (isUnifiedApp()) packageName else LEGACY_LAUNCHER_PACKAGE
internal fun Context.policyAuthority(): String = if (isUnifiedApp()) "$packageName.policy" else "org.kidsphone.policy"
internal fun Context.policyPermission(): String = if (isUnifiedApp()) "$packageName.POLICY" else "org.kidsphone.POLICY"
