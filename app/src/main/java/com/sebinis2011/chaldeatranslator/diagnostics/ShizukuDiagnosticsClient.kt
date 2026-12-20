package com.sebinis2011.chaldeatranslator.diagnostics

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import rikka.shizuku.Shizuku

object ShizukuDiagnosticsClient {
    private const val REQUEST_CODE = 7402

    fun status(): String = try {
        when {
            !Shizuku.pingBinder() -> "Shizuku no está iniciado"
            Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> "Falta autorización para ChaldeaTranslator"
            Shizuku.getUid() == 0 -> "Conectado · backend root"
            Shizuku.getUid() == 2000 -> "Conectado · backend ADB"
            else -> "Conectado · UID " + Shizuku.getUid()
        }
    } catch (_: Exception) {
        "Shizuku no está disponible"
    }

    fun requestPermission(): String = try {
        if (!Shizuku.pingBinder()) {
            "Inicia Shizuku y vuelve a intentarlo."
        } else if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
            "Autorización ya concedida."
        } else {
            Shizuku.requestPermission(REQUEST_CODE)
            "Solicitud enviada. Autoriza ChaldeaTranslator en Shizuku y vuelve a pulsar."
        }
    } catch (error: Exception) {
        "No se pudo solicitar permiso: " + (error.message ?: error.javaClass.simpleName)
    }

    suspend fun collectRecentLogs(context: Context): String = withContext(Dispatchers.IO) {
        if (!Shizuku.pingBinder()) return@withContext "Shizuku no está iniciado."
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            return@withContext "Falta autorización de Shizuku. Pulsa Conectar y concede el permiso."
        }

        suspendCancellableCoroutine { continuation ->
            val args = Shizuku.UserServiceArgs(
                ComponentName(context, ChaldeaShizukuService::class.java)
            ).processNameSuffix("diagnostics")
                .daemon(false)
                .debuggable(false)
                .version(1)
                .tag("chaldea-translator-diagnostics")

            lateinit var connection: ServiceConnection
            connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                    Thread {
                        val result = try {
                            val remote = IChaldeaDiagnostics.Stub.asInterface(binder)
                            remote.collectRecentLogs(300, android.os.Process.myPid())
                        } catch (error: Exception) {
                            "Error consultando el servicio Shizuku: " +
                                (error.message ?: error.javaClass.simpleName)
                        }
                        runCatching { Shizuku.unbindUserService(args, connection, false) }
                        if (continuation.isActive) continuation.resume(result)
                    }.start()
                }

                override fun onServiceDisconnected(name: ComponentName?) {
                    if (continuation.isActive) continuation.resume("El servicio Shizuku se desconectó.")
                }
            }
            continuation.invokeOnCancellation {
                runCatching { Shizuku.unbindUserService(args, connection, false) }
            }
            try {
                Shizuku.bindUserService(args, connection)
            } catch (error: Exception) {
                if (continuation.isActive) continuation.resume(
                    "No se pudo iniciar el servicio Shizuku: " +
                        (error.message ?: error.javaClass.simpleName)
                )
            }
        }
    }
}
