package com.example.myapplication.pw27.release

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import com.example.myapplication.BuildConfig
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

/** Інформація про встановлену збірку, отримана під час виконання (а не з вихідного коду). */
data class BuildInfo(
    val applicationId: String,
    val versionName: String,
    val versionCode: Long,
    val flavor: String,
    val buildType: String,
    val debuggable: Boolean,
    /** Ім'я класу-маркера після збірки: в release R8 перейменовує його (обфускація). */
    val probeClass: String,
    val certSubject: String,
    val certSha256: String,
    val certValidTo: String,
    val apkBytes: Long,
    val installer: String,
    val minSdk: Int,
    val targetSdk: Int,
    val device: String,
    val android: String,
) {
    val obfuscated: Boolean get() = !probeClass.endsWith(ReleaseProbe.ORIGINAL_SIMPLE_NAME)
    val debugCertificate: Boolean get() = certSubject.contains("Android Debug")
}

/** Клас-маркер: його ім'я у збірці показує, чи увімкнено обфускацію R8. */
class ReleaseProbe {
    companion object {
        const val ORIGINAL_SIMPLE_NAME = "ReleaseProbe"
    }
}

/** Пункт контрольного списку готовності до публікації в Google Play. */
data class ReadinessItem(val title: String, val passed: Boolean, val detail: String)

object BuildInspector {
    /** Мінімальний targetSdk для нових застосунків і оновлень у Google Play станом на 2026 рік. */
    const val PLAY_MIN_TARGET_SDK = 35

    fun inspect(context: Context): BuildInfo {
        val pm = context.packageManager
        val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        val app = context.applicationInfo
        val cert = info.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()?.let { bytes ->
            CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(bytes)) as X509Certificate
        }
        val apkBytes = (listOf(app.sourceDir) + app.splitSourceDirs.orEmpty()).sumOf { File(it).length() }
        val installer = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) pm.getInstallSourceInfo(context.packageName).installingPackageName
            else @Suppress("DEPRECATION") pm.getInstallerPackageName(context.packageName)
        }.getOrNull()
        return BuildInfo(
            applicationId = context.packageName,
            versionName = info.versionName.orEmpty(),
            versionCode = info.longVersionCode,
            flavor = BuildConfig.FLAVOR,
            buildType = BuildConfig.BUILD_TYPE,
            debuggable = app.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0,
            probeClass = ReleaseProbe::class.java.name,
            certSubject = cert?.subjectX500Principal?.name ?: "—",
            certSha256 = cert?.encoded?.let(::sha256) ?: "—",
            certValidTo = cert?.notAfter?.let { java.text.SimpleDateFormat("dd.MM.yyyy", java.util.Locale.ROOT).format(it) } ?: "—",
            apkBytes = apkBytes,
            installer = when (installer) {
                null -> "adb / невідомо"
                "com.android.vending" -> "Google Play"
                "com.google.android.packageinstaller", "com.android.packageinstaller" -> "інсталятор пакетів"
                else -> installer
            },
            minSdk = app.minSdkVersion,
            targetSdk = app.targetSdkVersion,
            device = "${Build.MANUFACTURER} ${Build.MODEL}",
            android = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
        )
    }

    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(":") { "%02X".format(it) }

    /** Перевірки, які Google Play та здоровий глузд вимагають від релізної збірки. */
    fun readiness(b: BuildInfo): List<ReadinessItem> = listOf(
        ReadinessItem("targetSdk ≥ $PLAY_MIN_TARGET_SDK", b.targetSdk >= PLAY_MIN_TARGET_SDK, "targetSdk ${b.targetSdk}, minSdk ${b.minSdk}"),
        ReadinessItem("Збірка не debuggable", !b.debuggable, if (b.debuggable) "debuggable=true — Play відхилить пакет" else "debuggable=false"),
        ReadinessItem("Підпис ключем розробника", !b.debugCertificate, b.certSubject),
        ReadinessItem("Обфускація R8", b.obfuscated, "${ReleaseProbe.ORIGINAL_SIMPLE_NAME} → ${b.probeClass}"),
        ReadinessItem("Власний applicationId", !b.applicationId.startsWith("com.example"), b.applicationId),
        ReadinessItem("versionCode > 0", b.versionCode > 0, "versionCode ${b.versionCode}, versionName ${b.versionName}"),
    )
}
