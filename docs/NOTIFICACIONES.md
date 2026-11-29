# Notificaciones en PomodoroTec (Laboratorio 15)

Este documento explica cómo funcionan las notificaciones de la app, primero en el proyecto
base y luego con los cambios que hice en la rama `lab15/notificaciones`.

## 1. Piezas que intervienen

| Pieza | Archivo | Para qué sirve |
|-------|---------|----------------|
| Permiso `POST_NOTIFICATIONS` | `AndroidManifest.xml` | Desde Android 13 (API 33) la app debe pedir permiso para notificar. |
| Pedido del permiso | `MainActivity.requestNotificationPermission()` | Muestra el diálogo del sistema la primera vez. |
| Canales | `PomodoroNotifications.createChannels()` | Desde Android 8 (API 26) toda notificación pertenece a un canal. La importancia, el sonido y la vibración se definen en el canal, no en la notificación. |
| Construcción | `NotificationCompat.Builder` | Arma la notificación: icono, título, texto, estilo, progreso, acciones. |
| Publicación | `NotificationManagerCompat.notify(id, ...)` | Muestra la notificación. Si se usa el mismo `id`, se actualiza la existente en vez de crear otra. |
| Acciones | `PendingIntent.getBroadcast` + `PomodoroReceiver` | Los botones (Pausar, Reanudar, Saltar descanso, Detener) envían un broadcast que recibe la app. |
| Tocar la notificación | `PendingIntent.getActivity` | Abre `MainActivity`. |

## 2. Cómo estaba en el proyecto base

- Un solo canal `pomodoro_channel` con `IMPORTANCE_HIGH`.
- `PomodoroViewModel.showNotification()` se llamaba en `startFocusSession()` (al tocar Iniciar y al
  terminar el descanso) y en `startBreakSession()` (al terminar la concentración).
- Usaba `BigPictureStyle` con una imagen (diana / taza), color por fase, `setProgress`, sonido y
  vibración en el builder, y 3 o 4 botones.

Problemas que encontré probándolo en el emulador (API 37):

1. **La barra de progreso salía llena al iniciar**: calculaba `restante * 100 / total` en lugar del
   tiempo transcurrido.
2. **El texto no se leía**: con `BigPictureStyle` expandido solo se ve la imagen; el mensaje
   "Restan 25:00 ¡Mantén el enfoque!" queda oculto y, además, nunca se actualizaba.
3. **`setSound`, `setVibrate`, `setLights` y `setPriority` no hacen nada desde Android 8**, porque
   eso lo decide el canal. `setColorized(true)` solo aplica a servicios en primer plano.
4. **Pausar y Reanudar aparecían siempre juntos** y al pausar la notificación seguía igual.
   Reanudar llamaba directo a `startTimer()` aunque el temporizador ya estuviera corriendo, y en la
   app no había forma de reanudar: el botón Iniciar volvía a empezar desde 25:00.
5. **Todas las notificaciones sonaban fuerte** (ringtone para concentración), incluso cuando el usuario
   mismo tocaba Iniciar y estaba mirando la app.
6. El `PomodoroReceiver` estaba `exported="true"` con un `intent-filter`, así que cualquier app
   podía mandarle `END_TIMER`.

## 3. Cómo quedó (mi versión)

### 3.1 Dos canales

```kotlin
NotificationChannel(CHANNEL_TIMER, "Temporizador en curso", IMPORTANCE_LOW)   // silencioso
NotificationChannel(CHANNEL_ALERTS, "Cambios de fase", IMPORTANCE_HIGH)        // sonido + vibración
```

Así el usuario, desde Ajustes > Notificaciones, puede silenciar las alertas pero seguir viendo el
cronómetro, o al revés. También borro el canal viejo con `deleteNotificationChannel`.

### 3.2 Notificación en curso (ID 1)

Se publica en `startTimer()` y se actualiza en pausa:

- `setUsesChronometer(true)` + `setChronometerCountDown(true)` + `setWhen(ahora + restante)`:
  el sistema muestra la cuenta regresiva solo, sin re-publicar cada segundo.
- `setProgress(100, porcentajeTranscurrido, false)`: la barra avanza de verdad. Solo se vuelve a
  publicar cuando cambia el porcentaje.
- `setOngoing(true)` mientras corre (no se descarta por accidente), `setOnlyAlertOnce(true)` y
  `setSilent(true)` para que las actualizaciones no suenen.
- Acciones según el estado:
  - corriendo: **Pausar**, **Detener** (+ **Saltar descanso** si es descanso)
  - en pausa: **Reanudar**, **Detener**, y el texto dice cuánto falta.
- `VISIBILITY_PUBLIC` para que se vea en la pantalla de bloqueo.

### 3.3 Alerta de cambio de fase (ID 2)

Solo se lanza cuando la fase cambia sola (terminó el tiempo), no cuando el usuario toca Iniciar.

- Al terminar la concentración: "☕ ¡Pomodoro #N completado!" con sugerencias para el descanso y
  botón **Saltar descanso**.
- Al terminar el descanso: "🍅 ¡Fin del descanso! Volvamos al foco".
- `BigTextStyle` para que el mensaje completo se lea al expandir, icono grande del tomate y color
  de la fase.
- `setTimeoutAfter(60_000)` y `setAutoCancel(true)` para no acumular avisos viejos.

### 3.4 Receptor de acciones

`PomodoroReceiver` ahora es `exported="false"` (solo lo usan nuestros `PendingIntent` explícitos)
y usa `resumeTimer()` para continuar desde donde quedó. Si la app ya no está viva, limpia la
notificación huérfana. Al tocar **Detener** o **Reiniciar**, y en `onCleared()` del ViewModel,
se cancelan ambas notificaciones.

## 4. Modo prueba

En `PomodoroViewModel` está `TEST_MODE = true`: concentración de 25 segundos y descanso de 5
segundos, para poder comprobar las notificaciones sin esperar 25 minutos. Para usar la app de
verdad se cambia a `false`.

## 5. Limitación conocida

El temporizador vive en el `ViewModel` (con `CountDownTimer`), así que si el sistema mata el
proceso la cuenta se detiene. Para que siga en segundo plano habría que moverlo a un
*foreground service* (que además permite `setColorized`) o programar el fin de fase con
`AlarmManager` / `WorkManager`. La dependencia de WorkManager está en el `build.gradle`, pero el
proyecto base no la usa todavía.
