package com.bpareja.pomodorotec.pomodoro

import android.app.Application
import android.content.Context
import android.os.CountDownTimer
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.bpareja.pomodorotec.notifications.PomodoroNotifications
import com.bpareja.pomodorotec.utils.DataSyncManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent

enum class Phase {
    FOCUS, BREAK
}

class PomodoroViewModel(application: Application) : AndroidViewModel(application) {
    init {
        instance = this
    }
    // Singleton para acceder al ViewModel desde el BroadcastReceiver
    companion object {
        internal var instance: PomodoroViewModel? = null
        fun skipBreak() {
            instance?.startFocusSession()  // Saltar el descanso y comenzar sesión de concentración
        }

        // Modo prueba: true = 25 s de concentración y 5 s de descanso para poder probar
        // las notificaciones sin esperar 25 minutos. Poner en false para el uso real.
        const val TEST_MODE = true
        private const val SECOND = 1000L
        private const val MINUTE = 60 * SECOND
        val FOCUS_DURATION = if (TEST_MODE) 25 * SECOND else 25 * MINUTE
        val BREAK_DURATION = if (TEST_MODE) 5 * SECOND else 5 * MINUTE

        fun formatTime(millis: Long): String {
            val totalSeconds = millis / 1000
            return String.format("%02d:%02d", totalSeconds / 60, totalSeconds % 60)
        }
    }

    private val context = getApplication<Application>().applicationContext

    // Estados observables (LiveData)
    private val _timeLeft = MutableLiveData(formatTime(FOCUS_DURATION)) // Tiempo mostrado en UI
    val timeLeft: LiveData<String> = _timeLeft

    private val _isRunning = MutableLiveData(false) // Estado del timer
    val isRunning: LiveData<Boolean> = _isRunning

    private val _currentPhase = MutableLiveData(Phase.FOCUS)// Fase actual
    val currentPhase: LiveData<Phase> = _currentPhase

    private val _isSkipBreakButtonVisible = MutableLiveData(false)// Visibilidad botón saltar
    val isSkipBreakButtonVisible: LiveData<Boolean> = _isSkipBreakButtonVisible

    private val _progress = MutableLiveData(0f) // Progreso (0-1)
    val progress: LiveData<Float> = _progress

    // Variables de control del timer
    private var countDownTimer: CountDownTimer? = null

    private var totalTimeInMillis: Long = FOCUS_DURATION // Tiempo total (25 min)
    private var timeRemainingInMillis: Long = FOCUS_DURATION // Tiempo inicial para FOCUS

    // Cantidad de pomodoros (sesiones de concentración) terminados desde el último reinicio
    private var completedPomodoros = 0
    // Último porcentaje publicado en la notificación, para no re-publicarla cada segundo
    private var lastNotifiedPercent = -1

    // ----------- FUNCIONES PRINCIPALES ------------

    /** Iniciar desde la app o "Saltar descanso": el usuario ya está mirando, no hace falta sonar. */
    fun startFocusSession() = beginPhase(Phase.FOCUS, announce = false)

    /**
     * Prepara los estados de una fase y arranca el temporizador.
     * @param announce true cuando el cambio de fase fue automático (terminó el tiempo):
     *                 en ese caso se lanza la alerta con sonido.
     */
    private fun beginPhase(phase: Phase, announce: Boolean) {
        countDownTimer?.cancel()
        val duration = if (phase == Phase.FOCUS) FOCUS_DURATION else BREAK_DURATION
        _currentPhase.value = phase
        timeRemainingInMillis = duration
        totalTimeInMillis = duration
        _timeLeft.value = formatTime(duration)
        _progress.value = 0f
        _isSkipBreakButtonVisible.value = phase == Phase.BREAK

        if (announce) {
            PomodoroNotifications.showPhaseAlert(context, phase, completedPomodoros)
        } else {
            PomodoroNotifications.cancelAlert(context)
        }
        startTimer()
    }

    fun startTimer() {
        countDownTimer?.cancel()
        _isRunning.value = true
        lastNotifiedPercent = -1
        refreshTimerNotification()

        countDownTimer = object : CountDownTimer(timeRemainingInMillis, 1000) {
            override fun onTick(millisUntilFinished: Long) {
                timeRemainingInMillis = millisUntilFinished
                _timeLeft.value = formatTime(millisUntilFinished)
                val progress = 1f - (millisUntilFinished.toFloat() / totalTimeInMillis.toFloat())
                _progress.value = progress

                // La cuenta regresiva de la notificación la lleva el sistema (cronómetro);
                // solo se vuelve a publicar cuando cambia el porcentaje de la barra.
                val percent = (progress * 100).toInt()
                if (percent != lastNotifiedPercent) refreshTimerNotification()

                // ----------- GUARDAR DATOS PARA EL WIDGET -------------
                updateWidgetData()
            }
            override fun onFinish() {
                _isRunning.value = false
                _progress.value = 1f
                when (_currentPhase.value) {
                    Phase.FOCUS -> {
                        completedPomodoros++
                        beginPhase(Phase.BREAK, announce = true)
                    }
                    Phase.BREAK -> beginPhase(Phase.FOCUS, announce = true)
                    null -> {}
                }
            }
        }.start()
    }

    /** Continúa desde donde se pausó (acción "Reanudar" de la notificación). */
    fun resumeTimer() {
        if (_isRunning.value != true) startTimer()
    }

    fun updateDurations(sessionDuration: Int, breakDuration: Int) {
        DataSyncManager.sendPomodoroData(
            context = getApplication(),
            sessionDuration = sessionDuration,
            breakDuration = breakDuration
        )
    }

    fun updateTimerData() {
        DataSyncManager.sendPomodoroData(
            context = getApplication(),
            sessionDuration = 25,
            breakDuration = 5
        )
    }

    fun pauseTimer() {
        countDownTimer?.cancel()
        _isRunning.value = false
        refreshTimerNotification() // cambia a "Sesión en pausa" con el botón Reanudar
    }

    fun resetTimer() {
        countDownTimer?.cancel()
        _isRunning.value = false
        _currentPhase.value = Phase.FOCUS
        timeRemainingInMillis = FOCUS_DURATION
        totalTimeInMillis = timeRemainingInMillis
        _timeLeft.value = formatTime(FOCUS_DURATION)
        _progress.value = 0f
        _isSkipBreakButtonVisible.value = false
        completedPomodoros = 0
        PomodoroNotifications.cancelAll(context) // sin sesión activa no tiene sentido mostrar nada
        updateWidgetData()
    }

    private fun refreshTimerNotification() {
        val percent = (((totalTimeInMillis - timeRemainingInMillis) * 100) / totalTimeInMillis).toInt()
        lastNotifiedPercent = percent
        PomodoroNotifications.showTimer(
            context = context,
            phase = _currentPhase.value ?: Phase.FOCUS,
            remainingMillis = timeRemainingInMillis,
            totalMillis = totalTimeInMillis,
            isRunning = _isRunning.value == true,
            completedPomodoros = completedPomodoros
        )
    }

    override fun onCleared() {
        // Si la actividad se cierra definitivamente, el temporizador muere con el ViewModel:
        // se quitan las notificaciones para no dejar una cuenta regresiva "fantasma".
        countDownTimer?.cancel()
        PomodoroNotifications.cancelAll(context)
        if (instance === this) instance = null
        super.onCleared()
    }

    // -------------- ACTUALIZACIÓN DE WIDGET -----------------

    private fun updateWidgetData() {
        // Guarda datos en SharedPreferences
        val prefs = context.getSharedPreferences("pomodoro_prefs", Context.MODE_PRIVATE)
        prefs.edit().apply {
            putString("phase", _currentPhase.value?.let { if (it == Phase.FOCUS) "Concentración" else "Descanso" } ?: "Concentración")
            putString("timeLeft", _timeLeft.value ?: "25:00")
            putInt("progress", ((1f - (timeRemainingInMillis.toFloat() / totalTimeInMillis.toFloat())) * 100).toInt())
            apply()
        }
        // Fuerza actualización de widget
        val intent = Intent(context, com.bpareja.pomodorotec.PomodoroWidgetProvider::class.java)
        intent.action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
        val ids = AppWidgetManager.getInstance(context)
            .getAppWidgetIds(ComponentName(context, com.bpareja.pomodorotec.PomodoroWidgetProvider::class.java))
        intent.putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
        context.sendBroadcast(intent)
    }
}
