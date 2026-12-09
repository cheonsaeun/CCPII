package com.silverpass.vehicle

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.silverpass.vehicle.ui.VehicleApp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class VehicleActivity : ComponentActivity() {
    private val viewModel: VehicleViewModel by viewModels()
    private var restoreWindow: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { VehicleApp(viewModel, ::showNavigationBesideApp) }
    }

    private fun showNavigationBesideApp() {
        if (!viewModel.state.value.canOperate) return
        val navigation = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_APP_MAPS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
        try {
            startActivity(navigation)
        } catch (e: ActivityNotFoundException) {
            Log.w("SilverPassWindow", "실행 가능한 내비게이션 앱이 없어요", e)
        } catch (e: SecurityException) {
            Log.w("SilverPassWindow", "내비게이션 창을 요청할 수 없어요", e)
        }

        restoreWindow?.cancel()
        restoreWindow = lifecycleScope.launch {
            delay(1_500)
            // 내비가 두 창을 모두 차지한 경우에만 실버패스 창을 다시 요청한다.
            if (!isFinishing && viewModel.state.value.canOperate && !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                val silverPass = Intent(this@VehicleActivity, VehicleActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
                applicationContext.startActivity(silverPass)
            }
        }
    }
}
