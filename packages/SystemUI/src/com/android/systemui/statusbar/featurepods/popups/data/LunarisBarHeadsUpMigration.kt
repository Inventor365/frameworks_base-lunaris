package com.android.systemui.statusbar.featurepods.popups.data

import android.content.Context
import android.provider.Settings
import com.android.systemui.CoreStartable
import com.android.systemui.dagger.SysUISingleton
import com.android.systemui.dagger.qualifiers.Application
import com.android.systemui.dagger.qualifiers.Background
import com.android.systemui.statusbar.featurepods.popups.shared.DynamicIslandFeatureSettings
import com.android.systemui.statusbar.featurepods.popups.shared.DynamicIslandFeatureSettings.readDynamicIslandFeatureEnabled
import java.util.concurrent.Executor
import javax.inject.Inject

@SysUISingleton
class LunarisBarHeadsUpMigration
@Inject
constructor(
    @Application private val context: Context,
    @Background private val executor: Executor,
) : CoreStartable {
    override fun start() {
        executor.execute(::migrate)
    }

    private fun migrate() {
        val resolver = context.contentResolver
        if (Settings.Global.getInt(resolver, KEY_MIGRATED, 0) != 0) return

        val barOwnedHeadsUp =
            resolver.readDynamicIslandFeatureEnabled(
                Settings.System.STATUS_BAR_SHOW_DYNAMIC_ISLAND,
                defaultValue = false,
            ) &&
                resolver.readDynamicIslandFeatureEnabled(
                    DynamicIslandFeatureSettings.NOTIFICATIONS,
                    defaultValue = false,
                )
        if (barOwnedHeadsUp) {
            Settings.Global.putInt(
                resolver,
                Settings.Global.HEADS_UP_NOTIFICATIONS_ENABLED,
                Settings.Global.HEADS_UP_ON,
            )
        }
        Settings.Global.putInt(resolver, KEY_MIGRATED, 1)
    }

    private companion object {
        const val KEY_MIGRATED = "lunaris_bar_heads_up_migrated"
    }
}
