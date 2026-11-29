package com.bpareja.pomodorotec

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.bpareja.pomodorotec.notifications.PomodoroNotifications
import com.bpareja.pomodorotec.pomodoro.PomodoroViewModel

class PomodoroReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val viewModel = PomodoroViewModel.instance
        if (viewModel == null) {
            // La app ya no está viva (no hay temporizador): se limpia la notificación huérfana
            PomodoroNotifications.cancelAll(context)
            return
        }
        when (intent.action) {
            PomodoroNotifications.ACTION_PAUSE -> viewModel.pauseTimer()
            PomodoroNotifications.ACTION_RESUME -> viewModel.resumeTimer() // sigue desde donde quedó
            PomodoroNotifications.ACTION_SKIP_BREAK -> PomodoroViewModel.skipBreak()
            PomodoroNotifications.ACTION_END -> viewModel.resetTimer() // Detiene, reinicia y quita la notificación
        }
    }
}