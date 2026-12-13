package com.gymlog.app.ui.common

import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf
import java.math.BigDecimal
import java.math.RoundingMode

enum class WeightUnit(val label: String, private val poundsPerUnit: Double) {
    POUNDS("lb", 1.0),
    PLATES("plates", 45.0);

    fun fromKg(kg: Double): Double = kg / 0.45359237 / poundsPerUnit
    fun toKg(value: Double): Double = value * poundsPerUnit * 0.45359237

    fun input(kg: Double): String = BigDecimal.valueOf(fromKg(kg))
        .setScale(4, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

    fun display(kg: Double): String = "${input(kg)} $label"

    fun parse(value: String): Double? = value.trim().replace(',', '.').toDoubleOrNull()
        ?.takeIf { it >= 0 && it.isFinite() }
        ?.let(::toKg)
        ?.takeIf(Double::isFinite)
}

data class WeightDisplay(val unit: WeightUnit, val select: (WeightUnit) -> Unit)

val LocalWeightDisplay = staticCompositionLocalOf { WeightDisplay(WeightUnit.POUNDS) {} }

fun Context.weightDisplayPreferences() = getSharedPreferences("display", Context.MODE_PRIVATE)

fun Context.savedWeightUnit(): WeightUnit =
    if (weightDisplayPreferences().getString("weight_unit", null) == WeightUnit.PLATES.name) {
        WeightUnit.PLATES
    } else {
        WeightUnit.POUNDS
    }
