package it.vdrive.app.recording

import java.math.BigDecimal
import java.math.RoundingMode

/** Litri, prezzo al litro e spesa di un rifornimento, tutti facoltativi. Stessi limiti del server. */
data class FuelAmounts(val liters: Double?, val priceEurL: Double?, val totalEur: Double?) {
    val isValid: Boolean
        get() = (liters == null || (liters > 0 && liters <= MAX_LITERS)) &&
            (priceEurL == null || (priceEurL > 0 && priceEurL <= MAX_PRICE)) &&
            (totalEur == null || (totalEur >= 0 && totalEur <= MAX_TOTAL))

    /** Con due valori calcola il terzo; altrimenti restano com'erano. */
    fun completed(): FuelAmounts {
        val l = liters?.takeIf { it > 0 }
        val p = priceEurL?.takeIf { it > 0 }
        val t = totalEur?.takeIf { it > 0 }
        return when {
            totalEur == null && l != null && p != null -> copy(totalEur = rounded(l * p, 2))
            priceEurL == null && l != null && t != null -> copy(priceEurL = rounded(t / l, 3))
            liters == null && p != null && t != null -> copy(liters = rounded(t / p, 2))
            else -> this
        }
    }

    private fun rounded(value: Double, digits: Int) =
        BigDecimal(value).setScale(digits, RoundingMode.HALF_UP).toDouble()

    private companion object {
        const val MAX_LITERS = 200.0
        const val MAX_PRICE = 10.0
        const val MAX_TOTAL = 1_000.0
    }
}
