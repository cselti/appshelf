package io.github.xtratter.appshelf

import android.app.ActivityManager
import android.content.Context
import android.content.res.Configuration
import android.net.Uri
import android.opengl.EGL14
import android.opengl.GLES20
import android.os.Build
import java.util.Locale
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLContext

// Taken from Zero Apps (https://github.com/AbsoluteXYZero/ZeroApps, GPL-3.0-or-later), which is based on AppShelf.
// Changed here: the versions of the Play Store and of Google Play services are those installed on the phone, if they are
// there. To the version of 2020 that Zero Apps names, Play sends replies without the category of an app.

/** Describes this phone to Google Play, in the form that the Play Store app uses. */
internal class DeviceProfile(private val ctx: Context) {
    private companion object {
        // for a phone without the Play Store or without Google Play services
        const val OLD_PLAY_VERSION_CODE = 82201710L
        const val OLD_PLAY_VERSION_NAME = "22.0.17-21 [0] [PR] 332555730"
        const val OLD_GOOGLE_SERVICES_VERSION = 203019037L
        const val SIM_OPERATOR = "38"
        const val CELL_OPERATOR = "310"
    }

    private val locale: Locale get() = Locale.getDefault()

    /** The version of an installed package as name and code; null — it is not installed. */
    private fun installed(pkg: String): Pair<String, Long>? = try {
        val info = if (Build.VERSION.SDK_INT >= 33) ctx.packageManager.getPackageInfo(pkg, android.content.pm.PackageManager.PackageInfoFlags.of(0))
        else @Suppress("DEPRECATION") ctx.packageManager.getPackageInfo(pkg, 0)
        val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
        info.versionName?.takeIf { it.isNotBlank() }?.let { it to code }
    } catch (e: android.content.pm.PackageManager.NameNotFoundException) {
        null
    }

    private val play by lazy { installed("com.android.vending") ?: (OLD_PLAY_VERSION_NAME to OLD_PLAY_VERSION_CODE) }
    private val PLAY_VERSION_NAME get() = play.first
    private val PLAY_VERSION_CODE get() = play.second
    private val GOOGLE_SERVICES_VERSION by lazy { installed("com.google.android.gms")?.second ?: OLD_GOOGLE_SERVICES_VERSION }

    /** For the log: as which Play Store the requests are made. */
    val client: String get() = "$PLAY_VERSION_NAME ($PLAY_VERSION_CODE)"

    val checkInUserAgent get() = "GoogleAuth/1.4 (${Build.DEVICE} ${Build.ID})"

    private fun encode(value: String) = Uri.encode(value).replace("(", "%28").replace(")", "%29")

    private val userAgent: String
        get() {
            val values = listOf(
                "api" to "3",
                "versionCode" to PLAY_VERSION_CODE.toString(),
                "sdk" to Build.VERSION.SDK_INT.toString(),
                "device" to encode(Build.DEVICE),
                "hardware" to encode(Build.HARDWARE),
                "product" to encode(Build.PRODUCT),
                "platformVersionRelease" to encode(Build.VERSION.RELEASE),
                "model" to encode(Build.MODEL),
                "buildId" to encode(Build.ID),
                "isWideScreen" to "false",
                "supportedAbis" to Build.SUPPORTED_ABIS.joinToString(";") { encode(it) },
            )
            return "Android-Finsky/$PLAY_VERSION_NAME (" + values.joinToString(",") { it.first + "=" + it.second } + ")"
        }

    /* [ZeroLabs] 2026-12-20 11:07 PM - edited: a language chosen in the app can have no country */
    fun headers(language: Locale): Map<String, String> = mapOf(
        "Accept-Language" to listOf(language.language, language.country).filter { it.isNotEmpty() }.joinToString("-"),
        "X-DFE-Client-Id" to "am-android-google",
        "User-Agent" to userAgent,
        "X-DFE-Content-Filters" to "",
        "X-DFE-Encoded-Targets" to PlayHeaders.ENCODED_TARGETS,
        "X-DFE-Phenotype" to PlayHeaders.PHENOTYPE,
        "X-Limit-Ad-Tracking-Enabled" to "false",
        "X-Ad-Id" to "",
        "X-DFE-UserLanguages" to language.toString(),
        "X-DFE-Request-Params" to "timeoutMs=4000",
        "X-DFE-MCCMNC" to SIM_OPERATOR,
        "X-DFE-Network-Type" to "4",
    )

    /** AndroidCheckinRequest: registers the phone and returns a device id. */
    fun checkInRequest(): ProtoWriter {
        val build = ProtoWriter()
            .text(1, Build.FINGERPRINT)
            .text(2, Build.HARDWARE)
            .text(3, Build.BRAND)
            .text(4, Build.getRadioVersion() ?: "unknown")
            .text(5, Build.BOOTLOADER)
            .text(6, "android-google")
            .number(7, System.currentTimeMillis() / 1000)
            .number(8, GOOGLE_SERVICES_VERSION)
            .text(9, Build.DEVICE)
            .number(10, Build.VERSION.SDK_INT)
            .text(11, Build.MODEL)
            .text(12, Build.MANUFACTURER)
            .text(13, Build.PRODUCT)
            .flag(14, false)
        val checkIn = ProtoWriter()
            .message(1, build)
            .number(2, 0)
            .text(6, CELL_OPERATOR)
            .text(7, SIM_OPERATOR)
            .text(8, "mobile-notroaming")
            .number(9, 0)
        return ProtoWriter()
            .number(2, 0)
            .message(4, checkIn)
            .text(6, locale.toString())
            .text(12, "UTC-10")
            .number(14, 3)
            .message(18, configuration())
            .number(20, 0)
    }

    /** DeviceConfigurationProto: what the phone supports. Play uses it to decide which apps fit. */
    fun configuration(): ProtoWriter {
        val config = ctx.resources.configuration
        val metrics = ctx.resources.displayMetrics
        val packages = ctx.packageManager
        val features = packages.systemAvailableFeatures.mapNotNull { it.name }
        val activityManager = ctx.getSystemService(ActivityManager::class.java)
        val writer = ProtoWriter()
            .number(1, config.touchscreen)
            .number(2, config.keyboard)
            .number(3, config.navigation)
            .number(4, config.screenLayout and Configuration.SCREENLAYOUT_SIZE_MASK)
            .flag(5, config.keyboard == Configuration.KEYBOARD_QWERTY)
            .flag(6, false)
            .number(7, metrics.densityDpi)
            .number(8, activityManager.deviceConfigurationInfo.reqGlEsVersion)
            .texts(9, packages.systemSharedLibraryNames.orEmpty().toList())
            .texts(10, features)
            .texts(11, Build.SUPPORTED_ABIS.toList())
            .number(12, metrics.widthPixels)
            .number(13, metrics.heightPixels)
            .texts(14, ctx.assets.locales.map { it.replace("-", "_") })
            .texts(15, glExtensions())
            .number(16, 0)
            .number(19, 0)
            .number(20, 8589935000L)
            .number(21, 8)
        for (feature in features) writer.message(26, ProtoWriter().text(1, feature).number(2, 0))
        return writer
    }

    /** Names of the OpenGL extensions. They are readable only inside an OpenGL context, so this creates a small one. */
    private fun glExtensions(): List<String> {
        val egl = EGLContext.getEGL() as EGL10
        val display = egl.eglGetDisplay(EGL10.EGL_DEFAULT_DISPLAY)
        if (!egl.eglInitialize(display, IntArray(2))) return emptyList()
        try {
            val wanted = intArrayOf(
                EGL10.EGL_RED_SIZE, 8, EGL10.EGL_GREEN_SIZE, 8, EGL10.EGL_BLUE_SIZE, 8,
                EGL10.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL10.EGL_SURFACE_TYPE, EGL10.EGL_PBUFFER_BIT,
                EGL10.EGL_NONE)
            val configs = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            if (!egl.eglChooseConfig(display, wanted, configs, 1, count) || count[0] == 0) return emptyList()
            val version = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL10.EGL_NONE)
            val context = egl.eglCreateContext(display, configs[0], EGL10.EGL_NO_CONTEXT, version)
            val size = intArrayOf(EGL10.EGL_WIDTH, 1, EGL10.EGL_HEIGHT, 1, EGL10.EGL_NONE)
            val surface = egl.eglCreatePbufferSurface(display, configs[0], size)
            egl.eglMakeCurrent(display, surface, surface, context)
            val names = GLES20.glGetString(GLES20.GL_EXTENSIONS)
            egl.eglMakeCurrent(display, EGL10.EGL_NO_SURFACE, EGL10.EGL_NO_SURFACE, EGL10.EGL_NO_CONTEXT)
            egl.eglDestroySurface(display, surface)
            egl.eglDestroyContext(display, context)
            return names.orEmpty().split(" ").filter { it.isNotEmpty() }
        } finally {
            egl.eglTerminate(display)
        }
    }
}

/** Fixed header values of a real Play Store client. The server expects them, but their content is opaque. */
internal object PlayHeaders {
    const val ENCODED_TARGETS =
        "CAESN/qigQYC2AMBFfUbyA7SM5Ij/CvfBoIDgxHqGP8R3xzIBvoQtBKFDZ4HAY4FrwSVMasHBO0O2Q8akgYRAQECAQO7AQEpKZ0CnwECAwRrAQYBr9PPAoK7sQMBAQMCBAkIDAgBAwEDBAICBAUZEgMEBAMLAQEBBQEBAcYBARYED+cBfS8CHQEKkAEMMxcBIQoUDwYHIjd3DQ4MFk0JWGYZEREYAQOLAYEBFDMIEYMBAgICAgICOxkCD18LGQKEAcgDBIQBAgGLARkYCy8oBTJlBCUocxQn0QUBDkkGxgNZQq0BZSbeAmIDgAEBOgGtAaMCDAOQAZ4BBIEBKUtQUYYBQscDDxPSARA1oAEHAWmnAsMB2wFyywGLAxol+wImlwOOA80CtwN26A0WjwJVbQEJPAH+BRDeAfkHK/ABASEBCSAaHQemAzkaRiu2Ad8BdXeiAwEBGBUBBN4LEIABK4gB2AFLfwECAdoENq0CkQGMBsIBiQEtiwGgA1zyAUQ4uwS8AwhsvgPyAcEDF27vApsBHaICGhl3GSKxAR8MC6cBAgItmQYG9QIeywLvAeYBDArLAh8HASI4ELICDVmVBgsY/gHWARtcAsMBpALiAdsBA7QBpAJmIArpByn0AyAKBwHTARIHAX8D+AMBcRIBBbEDmwUBMacCHAciNp0BAQF0OgQLJDuSAh54kwFSP0eeAQQ4M5EBQgMEmwFXywFo0gFyWwMcapQBBugBPUW2AVgBKmy3AR6PAbMBGQxrUJECvQR+8gFoWDsYgQNwRSczBRXQAgtRswEW0ALMAREYAUEBIG6yATYCRE8OxgER8gMBvQEDRkwLc8MBTwHZAUOnAXiiBakDIbYBNNcCIUmuArIBSakBrgFHKs0EgwV/G3AD0wE6LgECtQJ4xQFwFbUCjQPkBS6vAQqEAUZF3QIM9wEhCoYCQhXsBCyZArQDugIziALWAdIBlQHwBdUErQE6qQaSA4EEIvYBHir9AQVLmgMCApsCKAwHuwgrENsBAjNYswEVmgIt7QJnN4wDEnta+wGfAcUBxgEtEFXQAQWdAUAeBcwBAQM7rAEJATJ0LENrdh73A6UBhAE+qwEeASxLZUMhDREuH0CGARbd7K0GlQo"

    const val PHENOTYPE =
        "H4sIAAAAAAAAAB3OO3KjMAAA0KRNuWXukBkBQkAJ2MhgAZb5u2GCwQZbCH_EJ77QHmgvtDtbv-Z9_H63zXXU0NVPB1odlyGy7751Q3CitlPDvFd8lxhz3tpNmz7P92CFw73zdHU2Ie0Ad2kmR8lxhiErTFLt3RPGfJQHSDy7Clw10bg8kqf2owLokN4SecJTLoSwBnzQSd652_MOf2d1vKBNVedzg4ciPoLz2mQ8efGAgYeLou-l-PXn_7Sna1MfhHuySxt-4esulEDp8Sbq54CPPKjpANW-lkU2IZ0F92LBI-ukCKSptqeq1eXU96LD9nZfhKHdtjSWwJqUm_2r6pMHOxk01saVanmNopjX3YxQafC4iC6T55aRbC8nTI98AF_kItIQAJb5EQxnKTO7TZDWnr01HVPxelb9A2OWX6poidMWl16K54kcu_jhXw-JSBQkVcD_fPsLSZu6joIBAAA"
}
