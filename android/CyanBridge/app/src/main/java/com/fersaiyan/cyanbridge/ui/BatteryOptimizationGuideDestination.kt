package com.fersaiyan.cyanbridge.ui

import com.fersaiyan.cyanbridge.ui.nav.AppRoute
import com.fersaiyan.cyanbridge.ui.nav.NavScreen
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import com.fersaiyan.cyanbridge.ui.nav.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.getValue
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.fersaiyan.cyanbridge.R
import com.fersaiyan.cyanbridge.shared.prefs.AppPrefs
import com.fersaiyan.cyanbridge.shared.prefs.store
import com.fersaiyan.cyanbridge.shared.ui.battery.BatteryOptimizationGuideViewModel
import com.fersaiyan.cyanbridge.shared.ui.onboarding.BatteryOptimizationGuideScreen

class BatteryOptimizationGuideDestination : NavScreen() {
    private val viewModel by viewModels<BatteryOptimizationGuideViewModel> {
        viewModelFactory {
            initializer {
                val context = applicationContext
                BatteryOptimizationGuideViewModel(AppPrefs.Main.store(context)) { isBatteryOptimizationIgnored(context) }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        viewModel.refresh()
        setContent {
            BatteryOptimizationGuideScreen(
                optimizationIgnored = viewModel.optimizationIgnored,
                onDisableOptimization = ::openDisableBatteryOptimizationFlow,
                onOpenAppInfo = ::openAppInfo,
                onOpenOptimizationList = ::openBatteryOptimizationList,
                onContinue = { navigateToNext(viewModel.onContinue()) },
                onRemindLater = { navigateToNext(viewModel.onRemindLater()) },
                onDontShowAgain = { navigateToNext(viewModel.onDontShowAgain()) },
            )
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refresh()
    }

    private fun navigateToNext(onboardingCompleted: Boolean) {
        if (onboardingCompleted) {
            finish()
            return
        }
        // After battery optimization, continue to feature onboarding screens
        startActivity(AppRoute.ONBOARDING_FEATURE.intent(this))
        finish()
    }

    private fun openDisableBatteryOptimizationFlow() {
        // W630 개인 빌드: REQUEST_IGNORE_BATTERY_OPTIMIZATIONS 권한을 선언하지 않는다. 권한 없이
        // ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS 를 열면 아무 것도 바꿀 수 없는 화면이 뜨거나
        // SecurityException 이 난다. 대신 시스템의 배터리 최적화 앱 목록을 열어 사용자가 직접
        // "제한 없음"을 고를 수 있게 한다.
        openBatteryOptimizationList()
    }

    private fun openBatteryOptimizationList() {
        try {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            openAppInfo()
        }
    }

    private fun openAppInfo() {
        try {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:$packageName")
                }
            )
        } catch (_: ActivityNotFoundException) {
            // Best-effort fallback.
            Toast.makeText(this, getString(R.string.battery_opt_cant_open_settings), Toast.LENGTH_SHORT).show()
        }
    }

    companion object {
        fun launchIfNeeded(activity: AppCompatActivity) {
            if (!isPending(activity)) return
            activity.startActivity(AppRoute.BATTERY_GUIDE.intent(activity))
        }

        /** The guide would open now (it waits for an answer, or its reminder is due). */
        fun isPending(context: Context): Boolean =
            BatteryOptimizationGuideViewModel.shouldShow(AppPrefs.Main.store(context)) {
                isBatteryOptimizationIgnored(context)
            }

        private fun isBatteryOptimizationIgnored(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
            val pm = context.getSystemService(POWER_SERVICE) as PowerManager
            return pm.isIgnoringBatteryOptimizations(context.packageName)
        }
    }
}
