package eu.animaengine.android.floating

import android.app.AppOpsManager
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import eu.animaengine.android.AnimaApp
import eu.animaengine.android.MainActivity
import eu.animaengine.android.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Whether the floating characters are on screen. */
enum class FloatingState { STOPPED, RUNNING, PAUSED }

/**
 * The floating characters, kept on screen while the user wants them: a
 * foreground service the user starts from the app, with an ongoing
 * notification that pauses or stops them at once.
 *
 * It runs only while the app may draw over other apps; when the user takes
 * that permission back, it stops. It is never started by the system — not
 * after a reboot, not after its process ends (`START_NOT_STICKY`) — and
 * holds no wake lock. With the screen off or locked — windows above other
 * apps stay behind the lock screen — no frame is drawn. While the scene is
 * edited in the app, they step aside (`AnimaApp.floatingAside`).
 *
 * Its type is `specialUse` (docs/android/floating.md): showing the user's
 * characters above other apps fits none of the other types.
 */
class FloatingService : Service() {
    private var characters: FloatingCharacters? = null
    private var scope: CoroutineScope? = null
    private var permissionWatch: AppOpsManager.OnOpChangedListener? = null
    private var screenWatch: BroadcastReceiver? = null
    private var paused = false
    private val main = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stop()
            // From a notification left over from a run that has ended: nothing to pause.
            ACTION_PAUSE, ACTION_RESUME -> if (characters == null) stopSelf() else setPaused(intent.action == ACTION_PAUSE)
            else -> start()
        }
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        characters?.displayChanged()
    }

    override fun onDestroy() {
        tearDown()
        super.onDestroy()
    }

    private fun start() {
        // Foreground first, whatever follows: a service started as one that
        // stops before saying so takes the app down with it.
        goForeground()
        if (!Settings.canDrawOverlays(this)) {
            stop()
            return
        }
        if (characters != null) return
        val anima = application as AnimaApp
        val scope = MainScope().also { scope = it }
        val characters = FloatingCharacters(this, interactive = true).also { characters = it }
        characters.onFailed = {
            main.post {
                if (this.characters === characters) {
                    Toast.makeText(this, R.string.floating_failed, Toast.LENGTH_LONG).show()
                    stop()
                }
            }
        }
        characters.setPaused(paused)
        scope.launch { anima.settings.floatingTouches.collect(characters::setInteractive) }
        scope.launch { anima.framesPerSecond.collect(characters.runner::setFrameRate) }
        scope.launch { anima.floatingAside.collect(characters::setAside) }
        watchPermission()
        watchScreen(characters)
        _state.value = if (paused) FloatingState.PAUSED else FloatingState.RUNNING
    }

    private fun setPaused(paused: Boolean) {
        this.paused = paused
        characters?.setPaused(paused)
        _state.value = if (paused) FloatingState.PAUSED else FloatingState.RUNNING
        goForeground()
    }

    /** Every window away, the engine ended, the notification gone. */
    private fun stop() {
        tearDown()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun tearDown() {
        permissionWatch?.let { getSystemService(AppOpsManager::class.java).stopWatchingMode(it) }
        permissionWatch = null
        screenWatch?.let(::unregisterReceiver)
        screenWatch = null
        scope?.cancel()
        scope = null
        characters?.release()
        characters = null
        paused = false
        _state.value = FloatingState.STOPPED
    }

    /** Stop as soon as the user takes back the permission to draw over other apps. */
    private fun watchPermission() {
        val listener = AppOpsManager.OnOpChangedListener { _, _ ->
            main.post { if (characters != null && !Settings.canDrawOverlays(this)) stop() }
        }
        getSystemService(AppOpsManager::class.java)
            .startWatchingMode(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, packageName, listener)
        permissionWatch = listener
    }

    /** Draw only while the screen is on and unlocked: no one sees the characters otherwise. */
    private fun watchScreen(characters: FloatingCharacters) {
        val keyguard = getSystemService(KeyguardManager::class.java)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    Intent.ACTION_SCREEN_OFF -> characters.setShown(false)
                    Intent.ACTION_SCREEN_ON -> if (!keyguard.isKeyguardLocked) characters.setShown(true)
                    Intent.ACTION_USER_PRESENT -> characters.setShown(true)
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        screenWatch = receiver
    }

    private fun goForeground() {
        val notification = notification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.floating_title), NotificationManager.IMPORTANCE_LOW).apply {
                description = getString(R.string.floating_channel_description)
                setShowBadge(false)
            },
        )
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(MainActivity.EXTRA_OPEN, MainActivity.OPEN_FLOATING),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val pauseOrResume = if (paused) {
            NotificationCompat.Action(R.drawable.ic_play, getString(R.string.action_resume), action(ACTION_RESUME))
        } else {
            NotificationCompat.Action(R.drawable.ic_pause, getString(R.string.action_pause), action(ACTION_PAUSE))
        }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_floating)
            .setContentTitle(getString(R.string.floating_title))
            .setContentText(getString(if (paused) R.string.floating_notification_paused else R.string.floating_notification_running))
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(pauseOrResume)
            .addAction(NotificationCompat.Action(R.drawable.ic_close, getString(R.string.action_stop), action(ACTION_STOP)))
            .build()
    }

    private fun action(name: String): PendingIntent = PendingIntent.getService(
        this,
        name.hashCode(),
        Intent(this, FloatingService::class.java).setAction(name),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        private const val CHANNEL = "floating"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_START = "eu.animaengine.android.floating.START"
        private const val ACTION_STOP = "eu.animaengine.android.floating.STOP"
        private const val ACTION_PAUSE = "eu.animaengine.android.floating.PAUSE"
        private const val ACTION_RESUME = "eu.animaengine.android.floating.RESUME"

        private val _state = MutableStateFlow(FloatingState.STOPPED)

        /** Whether the floating characters are on screen, as it changes. */
        val state: StateFlow<FloatingState> = _state.asStateFlow()

        /** Show the floating characters: from the app, by the user's choice, with the permission given. */
        fun start(context: Context) {
            ContextCompat.startForegroundService(context, intent(context, ACTION_START))
        }

        fun stop(context: Context) = send(context, ACTION_STOP)

        fun setPaused(context: Context, paused: Boolean) = send(context, if (paused) ACTION_PAUSE else ACTION_RESUME)

        /** To the service while it runs; nothing when it does not. */
        private fun send(context: Context, action: String) {
            if (_state.value != FloatingState.STOPPED) context.startService(intent(context, action))
        }

        private fun intent(context: Context, action: String) =
            Intent(context, FloatingService::class.java).setAction(action)
    }
}
