package dev.tvhomemade.launcher

import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import dev.tvhomemade.launcher.ui.LauncherScreen
import dev.tvhomemade.launcher.ui.LoadState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private val repository by lazy { AppRepository(applicationContext, LayoutStore(applicationContext)) }
    // Owned here rather than recomputed in Compose so reordering only shuffles the existing
    // tiles instead of reloading every banner.
    private val state = mutableStateOf<LoadState>(LoadState.Loading)
    private var loadJob: Job? = null
    private val photo = mutableStateOf<ImageBitmap?>(null)
    private var photoJob: Job? = null
    private var started = false
    private var needsReload = true
    private var hasPhoto = true

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (started) reload() else needsReload = true
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // This is the home screen: Back has nowhere to go.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = Unit
        })

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        // Package broadcasts are protected and only the system can send them, so exporting is harmless.
        ContextCompat.registerReceiver(this, packageReceiver, filter, ContextCompat.RECEIVER_EXPORTED)

        setContent {
            LauncherScreen(
                state = state.value,
                photo = photo.value,
                onLaunch = ::launch,
                onOpenSettings = ::openSettings,
                loadInputs = ::loadInputs,
                onOpenInput = { startSafely(TvInputs.viewIntent(it), it.label) },
                // Each arrow press only reorders on screen; the result is saved once when moving ends.
                onMove = { app, delta -> rearrange { it.withMoved(app, delta) } },
                onChangeSection = { app -> rearrange { it.withSectionChanged(app) } },
                onMoveFinished = { (state.value as? LoadState.Ready)?.let { saveLayout(it.catalog) } },
            )
        }
    }

    override fun onStart() {
        super.onStart()
        started = true
        if (needsReload || state.value !is LoadState.Ready) {
            needsReload = false
            reload()
        }
        if (photo.value == null && hasPhoto) loadPhoto()
    }

    override fun onStop() {
        started = false
        photoJob?.cancel()
        photo.value = null
        super.onStop()
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            photoJob?.cancel()
            photo.value = null
        }
        // Drop cached tile banners while hidden under memory pressure so streaming apps get the RAM.
        if (!started && (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)) {
            loadJob?.cancel()
            state.value = LoadState.Loading
            needsReload = true
        }
    }

    override fun onDestroy() {
        unregisterReceiver(packageReceiver)
        super.onDestroy()
    }

    private fun reload() {
        loadJob?.cancel()
        loadJob = lifecycleScope.launch {
            state.value = try {
                LoadState.Ready(withContext(Dispatchers.Default) { repository.load() })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Could not load the app list", e)
                LoadState.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    private fun loadPhoto() {
        photoJob?.cancel()
        photoJob = lifecycleScope.launch {
            try {
                val loaded = withContext(Dispatchers.IO) { BackdropPhoto.load(applicationContext) }
                hasPhoto = loaded != null
                photo.value = loaded
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The home screen must keep working, so the photo is skipped, but not silently.
                Log.e(TAG, "Could not load the backdrop photo", e)
                hasPhoto = false
                Toast.makeText(this@MainActivity, "No se pudo leer la foto de fondo", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun rearrange(transform: (AppCatalog) -> AppCatalog) {
        val current = (state.value as? LoadState.Ready)?.catalog ?: return
        val updated = transform(current)
        if (updated != current) state.value = LoadState.Ready(updated)
    }

    private fun saveLayout(catalog: AppCatalog) {
        try {
            repository.save(catalog)
        } catch (e: IllegalStateException) {
            Log.e(TAG, "Could not save the layout", e)
            Toast.makeText(this, "No se pudo guardar el orden; se perderá al reiniciar", Toast.LENGTH_LONG).show()
        }
    }

    private fun launch(app: TvApp) {
        if (app.isLiveTv) {
            val tuner = try {
                TvInputs.tuner(this)
            } catch (e: RuntimeException) {
                Log.e(TAG, "Could not look up the TV tuner", e)
                null
            }
            if (tuner != null) {
                startSafely(TvInputs.viewIntent(tuner), app.label)
                return
            }
            // No tuner reported: opening the app normally is still better than nothing.
            Log.w(TAG, "No tuner input found; opening ${app.packageName} on its last source")
        }
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
            .setComponent(app.component)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        startSafely(intent, app.label)
    }

    private fun openSettings() {
        startSafely(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), "Ajustes")
    }

    /** Null means the list could not be read; the user has already been told. */
    private fun loadInputs(): List<TvInputEntry>? =
        try {
            TvInputs.load(this)
        } catch (e: RuntimeException) {
            Log.e(TAG, "Could not read TV inputs", e)
            Toast.makeText(this, "No se pudieron leer las entradas", Toast.LENGTH_LONG).show()
            null
        }

    private fun startSafely(intent: Intent, label: String) {
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            reportLaunchFailure(label, e)
        } catch (e: SecurityException) {
            reportLaunchFailure(label, e)
        }
    }

    private fun reportLaunchFailure(label: String, e: Exception) {
        Log.e(TAG, "Could not open $label", e)
        Toast.makeText(this, "No se pudo abrir $label", Toast.LENGTH_LONG).show()
        // The app may have been disabled or uninstalled behind our back; refresh the tiles.
        reload()
    }

    private companion object {
        const val TAG = "TvHomemade"
    }
}
