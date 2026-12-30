package com.marco90.mlfilemanager.wear

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build
import com.marco90.mlfilemanager.data.AppLog
import com.marco90.mlfilemanager.data.pump
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.io.IOException

/** Quello che si legge da un APK prima di installarlo. */
class ApkInfo(
    val label: String,
    val pkg: String,
    val version: String,
    val icon: Drawable?,
    /** Versione già installata, null se l'app non c'è. */
    val installed: String?,
    /** APK di sole risorse: è un quadrante nel formato di Google. */
    val watchFace: Boolean,
    val minSdk: Int,
)

/** Installa e disinstalla con il PackageInstaller di Android, che riporta anche il motivo degli errori. */
object Installer {
    sealed class State {
        data object Idle : State()
        class Working(val text: String) : State()
        class Done(val text: String) : State()
        /** [conflict]: è installata una versione con un'altra firma, va prima tolta. */
        class Failed(val text: String, val conflict: Boolean = false) : State()
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state
    fun reset() { _state.value = State.Idle }

    /** Da chiamare fuori dal thread principale. Null = il file non è un APK leggibile. */
    fun read(ctx: Context, f: File): ApkInfo? {
        val pm = ctx.packageManager
        val pi = pm.getPackageArchiveInfo(f.absolutePath, 0) ?: return null
        val ai = pi.applicationInfo ?: return null
        ai.sourceDir = f.absolutePath
        ai.publicSourceDir = f.absolutePath
        val installed = try { pm.getPackageInfo(pi.packageName, 0).versionName ?: "?" } catch (_: PackageManager.NameNotFoundException) { null }
        return ApkInfo(
            label = ai.loadLabel(pm).toString(),
            pkg = pi.packageName,
            version = pi.versionName ?: "?",
            icon = try { ai.loadIcon(pm) } catch (_: Exception) { null },
            installed = installed,
            watchFace = ai.flags and ApplicationInfo.FLAG_HAS_CODE == 0,
            minSdk = ai.minSdkVersion,
        )
    }

    /** Da chiamare fuori dal thread principale. */
    fun install(ctx: Context, f: File, info: ApkInfo) {
        if (info.minSdk > Build.VERSION.SDK_INT) {
            _state.value = State.Failed("Serve una versione più recente di Wear OS (API ${info.minSdk}, qui c'è la ${Build.VERSION.SDK_INT})")
            return
        }
        _state.value = State.Working("Preparo ${info.label}…")
        AppLog.i("Installa", "${info.pkg} ${info.version} da ${f.name}")
        val pi = ctx.packageManager.packageInstaller
        var id = -1
        try {
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(info.pkg)
                setSize(f.length())
                setInstallReason(PackageManager.INSTALL_REASON_USER)
                // Gli aggiornamenti di app già installate da qui non chiedono conferma, se Android lo consente
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            id = pi.createSession(params)
            pi.openSession(id).use { s ->
                s.openWrite("base.apk", 0, f.length()).use { out ->
                    f.inputStream().use { it.pump(out) }
                    s.fsync(out)
                }
                s.commit(sender(ctx, id, InstallReceiver.INSTALL, info.label, info.watchFace))
            }
            _state.value = State.Working("Installo ${info.label}…")
        } catch (e: Exception) {
            if (id >= 0) try { pi.abandonSession(id) } catch (_: Exception) { }
            fail(if (e is IOException) "Spazio insufficiente o file non leggibile: ${e.message}" else "Installazione non riuscita: ${e.message}")
        }
    }

    fun uninstall(ctx: Context, pkg: String, label: String) {
        _state.value = State.Working("Disinstallo $label…")
        try {
            ctx.packageManager.packageInstaller.uninstall(pkg, sender(ctx, pkg.hashCode(), InstallReceiver.UNINSTALL, label, false))
        } catch (e: Exception) { fail("Disinstallazione non riuscita: ${e.message}") }
    }

    private fun sender(ctx: Context, code: Int, action: String, label: String, face: Boolean) = PendingIntent.getBroadcast(
        ctx, code,
        Intent(ctx, InstallReceiver::class.java).setAction(action)
            .putExtra(InstallReceiver.LABEL, label).putExtra(InstallReceiver.FACE, face),
        // Modificabile: è Android ad aggiungere l'esito
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
    ).intentSender

    internal fun done(text: String) { AppLog.i("Installa", text); _state.value = State.Done(text) }
    internal fun fail(text: String, conflict: Boolean = false) { AppLog.w("Installa", text); _state.value = State.Failed(text, conflict) }
}

class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        val label = i.getStringExtra(LABEL) ?: "L'app"
        val remove = i.action == UNINSTALL
        val detail = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
        when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                try {
                    ctx.startActivity(confirm!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (e: Exception) {
                    Installer.fail("L'orologio non mostra la richiesta di conferma (${e.javaClass.simpleName}). Usa ADB.")
                }
            }
            PackageInstaller.STATUS_SUCCESS -> Installer.done(
                when {
                    remove -> "$label disinstallata"
                    i.getBooleanExtra(FACE, false) -> "Quadrante installato. Tieni premuto sul quadrante attuale e scegli $label."
                    else -> "$label installata"
                }
            )
            PackageInstaller.STATUS_FAILURE_ABORTED -> Installer.fail("Annullata")
            PackageInstaller.STATUS_FAILURE_CONFLICT -> Installer.fail("È già installata una versione con un'altra firma: va prima tolta.", true)
            PackageInstaller.STATUS_FAILURE_STORAGE -> Installer.fail("Spazio insufficiente sull'orologio")
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> Installer.fail("App non compatibile con questo orologio. $detail")
            PackageInstaller.STATUS_FAILURE_BLOCKED -> Installer.fail("Installazione bloccata dall'orologio. $detail")
            else -> if ("UPDATE_INCOMPATIBLE" in detail) Installer.fail("È già installata una versione con un'altra firma: va prima tolta.", true)
                else Installer.fail("Non riuscita. $detail")
        }
    }

    companion object {
        const val INSTALL = "com.marco90.mlfilemanager.wear.INSTALL"
        const val UNINSTALL = "com.marco90.mlfilemanager.wear.UNINSTALL"
        const val LABEL = "label"
        const val FACE = "face"
    }
}
