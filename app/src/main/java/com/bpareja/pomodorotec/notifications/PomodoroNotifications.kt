package com.bpareja.pomodorotec.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.bpareja.pomodorotec.MainActivity
import com.bpareja.pomodorotec.PomodoroReceiver
import com.bpareja.pomodorotec.R
import com.bpareja.pomodorotec.pomodoro.Phase

/**
 * Centraliza todo lo relacionado con las notificaciones del Pomodoro.
 *
 * Se usan dos canales para que el usuario pueda configurarlos por separado:
 *  - CHANNEL_TIMER: notificación fija con la cuenta regresiva (silenciosa, importancia baja).
 *  - CHANNEL_ALERTS: aviso cuando termina una fase (sonido + vibración, importancia alta).
 */
object PomodoroNotifications {

    const val CHANNEL_TIMER = "pomodoro_timer"
    const val CHANNEL_ALERTS = "pomodoro_alerts"
    private const val OLD_CHANNEL = "pomodoro_channel" // canal del proyecto base

    const val ID_TIMER = 1
    const val ID_ALERT = 2

    // Acciones que recibe PomodoroReceiver
    const val ACTION_PAUSE = "PAUSE_TIMER"
    const val ACTION_RESUME = "RESUME_TIMER"
    const val ACTION_SKIP_BREAK = "SKIP_BREAK"
    const val ACTION_END = "END_TIMER"

    private val FOCUS_COLOR = Color.rgb(178, 34, 34)  // rojo tomate
    private val BREAK_COLOR = Color.rgb(46, 139, 87)  // verde descanso

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java)

        val timerChannel = NotificationChannel(
            CHANNEL_TIMER, "Temporizador en curso", NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Muestra el tiempo restante de la sesión sin hacer ruido"
            setShowBadge(false)
        }

        val alertsChannel = NotificationChannel(
            CHANNEL_ALERTS, "Cambios de fase", NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Avisa cuando termina la concentración o el descanso"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 300, 200, 300)
            enableLights(true)
            lightColor = FOCUS_COLOR
            setSound(
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
        }

        manager.createNotificationChannel(timerChannel)
        manager.createNotificationChannel(alertsChannel)
        manager.deleteNotificationChannel(OLD_CHANNEL)
    }

    /**
     * Notificación fija que acompaña al temporizador mientras hay una sesión activa.
     * Si está corriendo usa el cronómetro del sistema en modo cuenta regresiva, así el
     * tiempo avanza solo sin tener que volver a publicar la notificación cada segundo.
     */
    fun showTimer(
        context: Context,
        phase: Phase,
        remainingMillis: Long,
        totalMillis: Long,
        isRunning: Boolean,
        completedPomodoros: Int
    ) {
        val isFocus = phase == Phase.FOCUS
        val elapsedPercent = if (totalMillis > 0)
            (((totalMillis - remainingMillis) * 100) / totalMillis).toInt().coerceIn(0, 100)
        else 0

        val title = when {
            !isRunning -> "⏸ Sesión en pausa"
            isFocus -> "🍅 Concentración · Pomodoro #${completedPomodoros + 1}"
            else -> "☕ Descanso"
        }
        val text = when {
            !isRunning -> "Quedan ${format(remainingMillis)}. Toca Reanudar cuando estés listo."
            isFocus -> "Llevas $elapsedPercent% de la sesión. ¡Sigue así!"
            else -> "Aléjate de la pantalla, estira y toma agua."
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_TIMER)
            .setSmallIcon(if (isFocus) R.drawable.baseline_center_focus_strong_24 else R.drawable.baseline_free_breakfast_24)
            .setColor(if (isFocus) FOCUS_COLOR else BREAK_COLOR)
            .setContentTitle(title)
            .setContentText(text)
            .setSubText(if (isFocus) "Concentración" else "Descanso")
            .setContentIntent(openAppIntent(context))
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(isRunning)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setProgress(100, elapsedPercent, false)

        if (isRunning) {
            builder.setUsesChronometer(true)
                .setChronometerCountDown(true)
                .setWhen(System.currentTimeMillis() + remainingMillis)
                .setShowWhen(true)
                .addAction(R.drawable.baseline_pause_circle_24, "Pausar", broadcast(context, ACTION_PAUSE, 1))
        } else {
            builder.setShowWhen(false)
                .addAction(R.drawable.ic_resume, "Reanudar", broadcast(context, ACTION_RESUME, 2))
        }
        if (!isFocus) {
            builder.addAction(R.drawable.ic_skip, "Saltar descanso", broadcast(context, ACTION_SKIP_BREAK, 3))
        }
        builder.addAction(R.drawable.ic_stop, "Detener", broadcast(context, ACTION_END, 4))

        notify(context, ID_TIMER, builder)
    }

    /**
     * Aviso con sonido cuando cambia la fase. Usa BigTextStyle para que el mensaje
     * completo se lea al expandir, y se borra solo al minuto para no acumular avisos.
     */
    fun showPhaseAlert(context: Context, newPhase: Phase, completedPomodoros: Int) {
        val isFocus = newPhase == Phase.FOCUS
        val title: String
        val body: String
        if (isFocus) {
            title = "🍅 ¡Fin del descanso! Volvamos al foco"
            body = "Empieza el Pomodoro #${completedPomodoros + 1}. Ten a la mano solo lo que necesitas " +
                "para tu tarea y deja el celular boca abajo."
        } else {
            title = "☕ ¡Pomodoro #$completedPomodoros completado!"
            body = "Buen trabajo. Tienes un descanso corto: levántate, estira el cuerpo y descansa la vista. " +
                "Te aviso cuando sea hora de volver."
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(if (isFocus) R.drawable.baseline_center_focus_strong_24 else R.drawable.baseline_free_breakfast_24)
            .setLargeIcon(BitmapFactory.decodeResource(context.resources, R.drawable.pomodoro))
            .setColor(if (isFocus) FOCUS_COLOR else BREAK_COLOR)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText(body)
                    .setSummaryText(if (isFocus) "Concentración" else "Descanso")
            )
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(openAppIntent(context))
            .setAutoCancel(true)
            .setTimeoutAfter(60_000)

        if (!isFocus) {
            builder.addAction(R.drawable.ic_skip, "Saltar descanso", broadcast(context, ACTION_SKIP_BREAK, 3))
        }

        notify(context, ID_ALERT, builder)
    }

    fun cancelAll(context: Context) {
        NotificationManagerCompat.from(context).apply {
            cancel(ID_TIMER)
            cancel(ID_ALERT)
        }
    }

    fun cancelAlert(context: Context) {
        NotificationManagerCompat.from(context).cancel(ID_ALERT)
    }

    private fun notify(context: Context, id: Int, builder: NotificationCompat.Builder) {
        // En Android 13+ el usuario puede negar el permiso: en ese caso no se publica nada.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) return
        NotificationManagerCompat.from(context).notify(id, builder.build())
    }

    private fun openAppIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun broadcast(context: Context, action: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, PomodoroReceiver::class.java).setAction(action)
        return PendingIntent.getBroadcast(
            context, requestCode, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun format(millis: Long): String {
        val s = millis / 1000
        return String.format("%02d:%02d", s / 60, s % 60)
    }
}
