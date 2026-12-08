package org.xrealflash

import org.json.JSONObject

/**
 * Strict model gate: the Russian firmware is built for the XREAL One Pro (SoC 603) only,
 * and the app must refuse everything else before a single byte is written.
 *
 * Rules copied from `installer/backend.py` (`identity()`, `load_package()`) and
 * `installer/profiles.py` (`validate_build()`) of davnozdu/xreal-one-pro-russian.
 */
object ModelGate {

    const val PID_ONE_PRO = 0x0436
    const val PID_ONE = 0x0438
    const val PID_ONE_S = 0x043e

    const val SOC = "15.1.03.603_20260914"

    val ACCEPTED_PILOTS = linkedSetOf("1.9.1.20260914175625", "2.0.0.20260920102250")
    val ONE_PRO_SKUS = linkedSetOf("X1112010", "X1112011")

    /** Profile the One Pro builds declare inside `pilot/xreal-build.json`. */
    const val PROFILE = "one-pro-603"

    data class Identity(val pid: Int, val soc: String, val pilot: String, val sku: String)

    data class Check(val name: String, val ok: Boolean, val detail: String)

    data class Verdict(val checks: List<Check>) {
        val flashable: Boolean get() = checks.isNotEmpty() && checks.all { it.ok }
        val failed: List<Check> get() = checks.filter { !it.ok }
    }

    fun modelName(pid: Int): String = when (pid) {
        PID_ONE_PRO -> "XREAL One Pro"
        PID_ONE -> "XREAL One"
        PID_ONE_S -> "XREAL 1S"
        else -> "неизвестная модель (PID %04x)".format(pid)
    }

    /**
     * @param expectedSha256 sha256 of the BIN as published in the release SHA256SUMS.txt,
     *   or null when the package was not downloaded from the release.
     */
    fun verify(identity: Identity, pkg: Container.Package?, expectedSha256: String?): Verdict {
        val checks = ArrayList<Check>(7)

        checks += Check(
            "Модель очков",
            identity.pid == PID_ONE_PRO,
            if (identity.pid == PID_ONE_PRO) "XREAL One Pro"
            else "${modelName(identity.pid)} — эта прошивка только для One Pro",
        )

        checks += Check(
            "SoC",
            identity.soc == SOC,
            if (identity.soc == SOC) SOC else "${identity.soc} — нужен $SOC",
        )

        checks += Check(
            "Pilot",
            identity.pilot in ACCEPTED_PILOTS,
            if (identity.pilot in ACCEPTED_PILOTS) identity.pilot
            else "${identity.pilot} — поддерживаются ${ACCEPTED_PILOTS.joinToString(" и ")}",
        )

        checks += Check(
            "SKU",
            identity.sku in ONE_PRO_SKUS,
            if (identity.sku in ONE_PRO_SKUS) identity.sku
            else "${identity.sku} — поддерживаются ${ONE_PRO_SKUS.joinToString(", ")}",
        )

        if (pkg == null) {
            checks += Check("Прошивка", false, "файл прошивки не проверен")
        } else {
            checks += buildCheck(pkg)
            checks += Check(
                "SHA256 прошивки",
                expectedSha256 != null && expectedSha256.equals(pkg.sha256, ignoreCase = true),
                when {
                    expectedSha256 == null -> "нет эталона из релиза"
                    expectedSha256.equals(pkg.sha256, ignoreCase = true) -> pkg.sha256
                    else -> "файл не совпадает с релизом: ${pkg.sha256}"
                },
            )
            checks += Check(
                "Версия Pilot в прошивке",
                pkg.pilot in ACCEPTED_PILOTS,
                if (pkg.pilot in ACCEPTED_PILOTS) pkg.pilot else "${pkg.pilot} — неизвестная сборка",
            )
        }
        return Verdict(checks)
    }

    private fun buildCheck(pkg: Container.Package): Check {
        val raw = pkg.build ?: return Check("Сборка в BIN", false, "в BIN нет ${Container.BUILD_INFO}")
        return try {
            val json = JSONObject(raw)
            val schema = json.optInt("schema", -1)
            val profile = json.optString("profile", "")
            val pilot = json.optString("pilot", "")
            val soc = json.optString("soc", "")
            val ok = schema == 2 && profile == PROFILE && pilot == pkg.pilot && soc == SOC
            Check(
                "Сборка в BIN",
                ok,
                if (ok) "$profile, $pilot"
                else "не наш профиль: schema=$schema profile='$profile' pilot='$pilot' soc='$soc'",
            )
        } catch (e: Exception) {
            Check("Сборка в BIN", false, "манифест не читается: ${e.message}")
        }
    }
}
